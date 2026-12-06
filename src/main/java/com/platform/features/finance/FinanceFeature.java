package com.platform.features.finance;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.platform.core.BaseDomainCore.ErrorCode;
import com.platform.core.BaseDomainCore.HasId;
import io.swagger.v3.oas.annotations.media.Schema;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectLoader;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.eclipse.jgit.treewalk.filter.PathFilter;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ============================================================================
 * ARKITEKTONISK VISITKORT: FinanceFeature (Vertical Feature Slice)
 * ============================================================================
 * @Spejler: frontend/src/features/finance/FinanceFeature.tsx
 *
 * FORMÅL (Til Censor, Vejleder & Nykommende Udviklere):
 * Demonstrerer finansiel sporbarhed og integration med enterprise billing- og
 * core-banking-systemer (Kill Bill & Apache Fineract) kombineret med kryptografisk
 * SHA-1 bilagsrevision i Eclipse JGit:
 *
 * ARKITEKTONISK OVERBLIK (5 TRIN):
 *   1. [Record/DTO: InvoiceDto], [Record/DTO: PaymentDto], [Record/DTO: RefundDto],
 *      [Record/DTO: FinancialVoucherDto] & [Record/DTO: LedgerSummaryDto]
 *      Java 17 `record` kontrakter der implementerer [Interface: HasId].
 *   2. [Service: FinanceGitService] (Persistent JGit Bilagsbogføring)
 *      Skriver enhver økonomisk hændelse til både klientens hovedbog
 *      (`clients/<uuid>/ledger.md`) og klinikkens hovedbog (`general-ledger/clinic-gl.md`)
 *      med en uforanderlig SHA-1 commit-hash.
 *   3. [Service: FineractClient] & [Service: KillBillClient]
 *      - [Service: FineractClient]: Dobbelt bogholderi (Debet = Kredit) mod kontoplanen
 *        (`1100 Bank`, `1200 Debitorer`, `2100 Klippekort-forpligtelser`,
 *        `4100 Konsultationsomsætning`, `4200 Abonnementsomsætning`).
 *      - [Service: KillBillClient]: Fakturaudstedelse, kreditnotaer og abonnementer.
 *   4. [Service: FinanceService]
 *      Orkestrerer samspillet mellem Kill Bill, Fineract og JGit og håndhæver
 *      Zero-Trust RBAC (en klient kan kun se egne bilag; kun terapeuter/admin
 *      kan udstede kreditnotaer eller læse klinikkens hovedbog).
 *   5. [Controller: FinanceController]
 *      REST-controller under `/api/v1/finance`.
 * ============================================================================
 */
public final class FinanceFeature {

    /** Konto 1100: Likvide beholdninger / Bank (Aktiv / ASSET). */
    public static final String GL_ACCOUNT_BANK = "1100";

    /** Konto 1200: Tilgodehavender fra salg / Debitorer (Aktiv / ASSET). */
    public static final String GL_ACCOUNT_ACCOUNTS_RECEIVABLE = "1200";

    /** Konto 2100: Forudbetalte klippekort-forpligtelser (Passiv / LIABILITY). */
    public static final String GL_ACCOUNT_PREPAID_CLIPS_LIABILITY = "2100";

    /** Konto 4100: Konsultationsomsætning (Indtægt / INCOME). */
    public static final String GL_ACCOUNT_CONSULTATION_REVENUE = "4100";

    /** Konto 4200: Abonnementsomsætning (Indtægt / INCOME). */
    public static final String GL_ACCOUNT_SUBSCRIPTION_REVENUE = "4200";

    /** Konto 4300: Platform Licens- & Adgangsomsætning (Indtægt / INCOME). */
    public static final String GL_ACCOUNT_PLATFORM_ACCESS_REVENUE = "4300";

    /** Standardpriser (2, 3, 4 og 5 DKK) for Enkeltsession, Abonnement/Klippekort, Therapist-adgang og Management-adgang. */
    public static final BigDecimal PRICE_SINGLE_SESSION_DKK = new BigDecimal("2.00");
    public static final BigDecimal PRICE_SUBSCRIPTION_DKK = new BigDecimal("3.00");
    public static final BigDecimal PRICE_CLIP_CARD_DKK = new BigDecimal("3.00");
    public static final BigDecimal PRICE_THERAPIST_ACCESS_DKK = new BigDecimal("4.00");
    public static final BigDecimal PRICE_MANAGEMENT_ACCESS_DKK = new BigDecimal("5.00");

    private FinanceFeature() {}

    // =========================================================================
    // 1. DTO CONTRACTS (Public Java Records implementing HasId)
    // =========================================================================

    public record InvoiceDto(
            UUID id,
            UUID clientUuid,
            UUID therapistUuid,
            UUID appointmentId,
            String invoiceNumber,
            BigDecimal amountNetDkk,
            BigDecimal vatRatePercent,
            BigDecimal amountVatDkk,
            BigDecimal amountGrossDkk,
            String currency,
            String status,
            String gitCommitHash,
            String createdAt
    ) implements HasId {}

    public record PaymentDto(
            UUID id,
            UUID invoiceId,
            UUID clientUuid,
            BigDecimal amountDkk,
            String paymentMethod,
            String status,
            String gitCommitHash,
            String paidAt
    ) implements HasId {}

    public record RefundDto(
            UUID id,
            UUID invoiceId,
            UUID clientUuid,
            BigDecimal refundAmountDkk,
            String reason,
            String status,
            String gitCommitHash,
            String refundedAt
    ) implements HasId {}

    public record FinancialVoucherDto(
            UUID id,
            UUID clientUuid,
            String voucherType,
            String summaryLine,
            String markdownBlock,
            String authorName,
            String commitHash,
            String referenceHash
    ) implements HasId {}

    public record LedgerSummaryDto(
            UUID id,
            UUID clientUuid,
            BigDecimal totalInvoicedGrossDkk,
            BigDecimal totalPaidDkk,
            BigDecimal totalRefundedDkk,
            BigDecimal outstandingReceivablesDkk,
            int invoiceCount,
            int voucherCommitCount
    ) implements HasId {}

    public record VippsAgreementDto(
            UUID id,
            UUID clientUuid,
            String agreementId,
            String productType,
            String planName,
            BigDecimal amountDkk,
            String currency,
            String paymentMethod,
            String maskedInstrument,
            String payoutIban,
            String vippsMsn,
            String grantedRole,
            String status,
            String gitCommitHash
    ) implements HasId {}

    // --- Typed Request Contracts ---

    public record SessionBillingRequestDto(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "uuid") String clientUuid,
            BigDecimal amount,
            BigDecimal amountGrossDkk,
            String currency,
            String description,
            String appointmentUuid,
            String clinicalCommitHash,
            Boolean payImmediately
    ) {}

    public record RefundInvoiceRequestDto(
            BigDecimal amount,
            String reason
    ) {}

    public record PrepaidTopUpRequestDto(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "uuid") String clientUuid,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal amount,
            Integer clips,
            String currency
    ) {}

    public record PrepaidConsumeRequestDto(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "uuid") String clientUuid,
            Integer clips,
            String appointmentUuid,
            String clinicalCommitHash
    ) {}

    public record CreateSubscriptionRequestDto(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "uuid") String clientUuid,
            String planName,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal monthlyAmount,
            String currency
    ) {}

    public record CreateInstallmentPlanRequestDto(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "uuid") String clientUuid,
            String description,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal principalAmount,
            Integer installmentsCount,
            String currency
    ) {}

    public record RepayInstallmentRequestDto(
            BigDecimal amount
    ) {}

    public record VippsCheckoutRequestDto(
            @Schema(format = "uuid") String clientUuid,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String productType,
            BigDecimal amount,
            String planName,
            String paymentMethod,
            String currency,
            Integer clips,
            String phoneNumber,
            String cardToken,
            String cardLast4,
            String cardBrand
    ) {}

    // --- Typed Response Contracts ---

    public record FinanceInvoiceItemDto(
            String id,
            String invoiceId,
            String invoiceNumber,
            String accountId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String clientUuid,
            String description,
            BigDecimal amount,
            BigDecimal amountGrossDkk,
            BigDecimal refundedAmount,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String currency,
            String status,
            String paymentId,
            String appointmentUuid,
            String createdAt,
            String creditNoteId,
            String refundReason,
            String journalEntryId,
            String settlementJournalEntryId,
            String reversalJournalEntryId,
            String referencedInvoiceCommitHash,
            String gitCommitHash
    ) {}

    public record PrepaidSavingsDto(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String savingsAccountId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String clientUuid,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal balance,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int remainingClips,
            BigDecimal clipUnitPrice,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String currency,
            String updatedAt,
            String journalEntryId,
            BigDecimal deductedAmount,
            String invoiceId,
            String gitCommitHash
    ) {}

    public record FinanceSubscriptionDto(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String subscriptionId,
            String accountId,
            String clientUuid,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String planName,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal monthlyAmount,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String currency,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String status,
            String initialInvoiceId,
            String createdAt,
            String journalEntryId,
            String gitCommitHash
    ) {}

    public record InstallmentPlanDto(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String loanId,
            String clientUuid,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String description,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal principalAmount,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal remainingPrincipal,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int installmentsCount,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int paidInstallments,
            BigDecimal installmentAmount,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String currency,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String status,
            String journalEntryId,
            String createdAt,
            BigDecimal paidAmount,
            String repaymentJournalEntryId,
            String invoiceId,
            String gitCommitHash
    ) {}

    public record GlAccountDto(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String glCode,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String code,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String type,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal totalDebits,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal totalCredits,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal balance
    ) {}

    public record GlJournalEntryDto(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String journalEntryId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String debitGlCode,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String debitAccountName,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String creditGlCode,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String creditAccountName,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal amount,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String currency,
            String referenceId,
            String comments,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String createdAt
    ) {}

    public record FinanceGitCommitDto(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String commitHash,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String fullHash,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String message,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String author,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String timestamp,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String snapshot
    ) {}

    public record FinanceCommitSnapshotDto(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String commitHash,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String fullHash,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String message,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String author,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String timestamp,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String generalLedgerSnapshot
    ) {}

    public record VippsTierConfigDto(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String productType,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String planName,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal amountDkk,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String payoutIban,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String vippsMsn,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String glAccount,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String grantedRole
    ) {}

    public record VippsTiersDto(
            @JsonProperty("THERAPIST_ACCESS")
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) VippsTierConfigDto therapistAccess,
            @JsonProperty("MANAGEMENT_ACCESS")
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) VippsTierConfigDto managementAccess
    ) {}

    public record VippsAgreementItemDto(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String agreementId,
            String subscriptionId,
            String clientUuid,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String productType,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String planName,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal amountDkk,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String currency,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String paymentMethod,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String maskedInstrument,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String payoutIban,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String vippsMsn,
            String glCreditAccount,
            String grantedRole,
            String keycloakRealmRole,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String status,
            Integer chargeCount,
            String lastChargeId,
            String createdAt,
            String gitCommitHash,
            String invoiceId,
            String journalEntryId
    ) {}

    public record VippsConfigDto(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String bundleSymbolicName,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String bundleVersion,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String pluginName,
            String apiBaseUrl,
            String merchantName,
            String merchantCvr,
            boolean remoteEnabled,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String clinicPayoutIban,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String clinicVippsMsn,
            BigDecimal singleSessionAmountDkk,
            BigDecimal subscriptionAmountDkk,
            BigDecimal clipCardAmountDkk,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) VippsTiersDto tiers,
            List<String> grantedRoles,
            List<VippsAgreementItemDto> agreements
    ) {}

    public record VippsCheckoutReceiptDto(
            String pluginName,
            String bundleSymbolicName,
            String agreementId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String vippsReferenceId,
            String chargeId,
            String redirectUrl,
            String merchantName,
            String merchantCvr,
            String apiBaseUrl,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String payoutIban,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String vippsMsn,
            String grantedRole,
            String keycloakRealmRole,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String status,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String clientUuid,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String productType,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String planName,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal amountDkk,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String currency,
            String paymentMethod,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String maskedInstrument,
            String invoiceId,
            String subscriptionId,
            String journalEntryId,
            String glCreditAccount,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String gitCommitHash,
            PrepaidSavingsDto prepaidSavings,
            FinanceSubscriptionDto subscription
    ) {}

    public record ClientFinanceOverviewDto(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String clientUuid,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<FinanceInvoiceItemDto> invoices,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) PrepaidSavingsDto prepaidSavings,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<FinanceSubscriptionDto> subscriptions,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<InstallmentPlanDto> installmentPlans,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<VippsAgreementItemDto> vippsAgreements,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) VippsConfigDto vippsConfig,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<FinanceGitCommitDto> gitHistory
    ) {}

    public record GeneralLedgerSummaryDto(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<GlAccountDto> chartOfAccounts,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<GlJournalEntryDto> journalEntries,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<VippsAgreementItemDto> vippsAgreements,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) VippsConfigDto vippsConfig,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<FinanceGitCommitDto> gitHistory
    ) {}

    // =========================================================================
    // 2. INFRASTRUCTURE CLIENTS & JGIT LEDGER PORTS (Kill Bill, Fineract, JGit)
    // =========================================================================

    @Service
    public static class FinanceGitService {

        @Value("${finance.git.repo-path:./finance-repo}")
        private String repoPath;

        private Git git;

        @PostConstruct
        public synchronized void init() {
            try {
                File repoDir = new File(repoPath);
                File gitDir = new File(repoDir, ".git");
                if (!gitDir.exists()) {
                    Files.createDirectories(Path.of(repoPath));
                    git = Git.init().setDirectory(repoDir).call();
                } else {
                    Repository repository = new FileRepositoryBuilder()
                            .setGitDir(gitDir)
                            .readEnvironment()
                            .build();
                    git = new Git(repository);
                }
            } catch (Exception e) {
                throw new IllegalStateException("Failed to initialize finance Git repository", e);
            }
        }

        public synchronized String commitFinancialVoucher(
                UUID clientUuid,
                String voucherType,
                String summaryLine,
                String markdownBlock,
                String authorName,
                String referenceHash
        ) {
            try {
                String clientRelPath = "clients/" + clientUuid + "/ledger.md";
                String glRelPath = "general-ledger/clinic-gl.md";

                File clientFile = new File(repoPath, clientRelPath);
                File glFile = new File(repoPath, glRelPath);
                Files.createDirectories(clientFile.getParentFile().toPath());
                Files.createDirectories(glFile.getParentFile().toPath());

                String refSuffix = (referenceHash != null && !referenceHash.isBlank())
                        ? " (Ref: #" + referenceHash + ")"
                        : "";
                String commitMessage = "[" + voucherType + "] " + summaryLine + refSuffix;

                String formattedEntry = "### " + commitMessage + "\n"
                        + "- **Forfatter:** " + authorName + "\n"
                        + "- **Klient UUID:** `" + clientUuid + "`\n"
                        + markdownBlock + "\n\n";

                Files.writeString(
                        clientFile.toPath(),
                        formattedEntry,
                        StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE,
                        StandardOpenOption.APPEND
                );
                Files.writeString(
                        glFile.toPath(),
                        formattedEntry,
                        StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE,
                        StandardOpenOption.APPEND
                );

                git.add()
                        .addFilepattern(clientRelPath)
                        .addFilepattern(glRelPath)
                        .call();

                RevCommit commit = git.commit()
                        .setSign(false)
                        .setAuthor(authorName, "finance-audit@platform.local")
                        .setMessage(commitMessage)
                        .call();

                return commit.getName().substring(0, 8);
            } catch (Exception e) {
                throw new IllegalStateException("Failed to commit financial voucher to JGit", e);
            }
        }

        public synchronized List<Map<String, String>> getClientFinanceHistory(UUID clientUuid) {
            String clientRelPath = "clients/" + clientUuid + "/ledger.md";
            return readFileCommitHistory(clientRelPath);
        }

        public synchronized List<Map<String, String>> getGeneralLedgerHistory() {
            return readFileCommitHistory("general-ledger/clinic-gl.md");
        }

        private List<Map<String, String>> readFileCommitHistory(String relativePath) {
            List<Map<String, String>> history = new ArrayList<>();
            File targetFile = new File(repoPath, relativePath);
            if (!targetFile.exists()) {
                return history;
            }
            try {
                Iterable<RevCommit> commits = git.log().addPath(relativePath).call();
                Repository repository = git.getRepository();
                for (RevCommit commit : commits) {
                    Map<String, String> item = new LinkedHashMap<>();
                    item.put("commitHash", commit.getName().substring(0, 8));
                    item.put("fullHash", commit.getName());
                    item.put("message", commit.getFullMessage());
                    item.put("author", commit.getAuthorIdent().getName());
                    item.put("timestamp", Instant.ofEpochSecond(commit.getCommitTime()).toString());
                    item.put("snapshot", readBlobAtCommit(repository, commit, relativePath));
                    history.add(item);
                }
                return history;
            } catch (Exception e) {
                throw new IllegalStateException("Failed to read finance Git history for " + relativePath, e);
            }
        }

        public synchronized Map<String, Object> getCommitSnapshot(String commitHashPrefix) {
            try {
                Repository repository = git.getRepository();
                ObjectId resolved = repository.resolve(commitHashPrefix);
                if (resolved == null) {
                    return null;
                }
                try (RevWalk revWalk = new RevWalk(repository)) {
                    RevCommit commit = revWalk.parseCommit(resolved);
                    Map<String, Object> result = new LinkedHashMap<>();
                    result.put("commitHash", commit.getName().substring(0, 8));
                    result.put("fullHash", commit.getName());
                    result.put("message", commit.getFullMessage());
                    result.put("author", commit.getAuthorIdent().getName());
                    result.put("timestamp", Instant.ofEpochSecond(commit.getCommitTime()).toString());
                    result.put("generalLedgerSnapshot", readBlobAtCommit(repository, commit, "general-ledger/clinic-gl.md"));
                    return result;
                }
            } catch (Exception e) {
                return null;
            }
        }

        private String readBlobAtCommit(Repository repository, RevCommit commit, String relativePath) throws IOException {
            try (TreeWalk treeWalk = new TreeWalk(repository)) {
                treeWalk.addTree(commit.getTree());
                treeWalk.setRecursive(true);
                treeWalk.setFilter(PathFilter.create(relativePath));
                if (treeWalk.next()) {
                    ObjectId objectId = treeWalk.getObjectId(0);
                    ObjectLoader loader = repository.open(objectId);
                    return new String(loader.getBytes(), StandardCharsets.UTF_8);
                }
                return "";
            }
        }

        @PreDestroy
        public synchronized void close() {
            if (git != null) {
                git.close();
            }
        }
    }

    @Service
    public static class FineractClient {

        @Value("${fineract.url:http://fineract:8080/fineract-provider/api/v1}")
        private String fineractUrl;

        @Value("${fineract.tenant-id:default}")
        private String tenantId;

        @Value("${fineract.username:mifos}")
        private String username;

        @Value("${fineract.password:password}")
        private String password;

        @Value("${finance.remote.enabled:false}")
        private boolean remoteEnabled;

        private final HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();

        private final Map<String, Map<String, Object>> glAccounts = new LinkedHashMap<>();
        private final List<Map<String, Object>> journalEntries = new ArrayList<>();
        private final Map<UUID, Map<String, Object>> savingsByClient = new ConcurrentHashMap<>();
        private final Map<String, Map<String, Object>> loansById = new ConcurrentHashMap<>();
        private final Map<UUID, List<String>> clientLoanIds = new ConcurrentHashMap<>();

        @PostConstruct
        public synchronized void initChartOfAccounts() {
            glAccounts.clear();
            journalEntries.clear();
            savingsByClient.clear();
            loansById.clear();
            clientLoanIds.clear();

            registerGlAccount("1100", "Bank / Likvider", "ASSET");
            registerGlAccount("1200", "Debitorer / Tilgodehavender", "ASSET");
            registerGlAccount("2100", "Forudbetalte Klippekort & Klient-saldi", "LIABILITY");
            registerGlAccount("4100", "Konsultationsomsætning", "INCOME");
            registerGlAccount("4200", "Abonnementsomsætning", "INCOME");
            registerGlAccount(GL_ACCOUNT_PLATFORM_ACCESS_REVENUE, "Platform Licens- & Adgangsomsætning", "INCOME");
        }

        private void registerGlAccount(String glCode, String name, String type) {
            Map<String, Object> acc = new LinkedHashMap<>();
            acc.put("glCode", glCode);
            acc.put("code", glCode);
            acc.put("name", name);
            acc.put("type", type);
            acc.put("totalDebits", BigDecimal.ZERO);
            acc.put("totalCredits", BigDecimal.ZERO);
            acc.put("balance", BigDecimal.ZERO);
            glAccounts.put(glCode, acc);
        }

        public void setRemoteConfiguration(String url, boolean enabled) {
            this.fineractUrl = url;
            this.remoteEnabled = enabled;
        }

        public synchronized Map<String, Object> postJournalEntry(
                String debitGlCode,
                String creditGlCode,
                BigDecimal amount,
                String currency,
                String referenceId,
                String comments
        ) {
            Map<String, Object> debitAcc = glAccounts.get(debitGlCode);
            Map<String, Object> creditAcc = glAccounts.get(creditGlCode);
            if (debitAcc == null || creditAcc == null) {
                throw new IllegalArgumentException("Unknown Fineract GL code: " + debitGlCode + " or " + creditGlCode);
            }

            String entryId = "FIN-JE-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
            sendFineractRequest(
                    "/journalentries",
                    "{\"currencyCode\":\"" + currency + "\",\"referenceNumber\":\"" + referenceId + "\","
                            + "\"comments\":\"" + comments + "\","
                            + "\"debits\":[{\"glAccountCode\":\"" + debitGlCode + "\",\"amount\":" + amount + "}],"
                            + "\"credits\":[{\"glAccountCode\":\"" + creditGlCode + "\",\"amount\":" + amount + "}]}"
            );

            updateAccountTotals(debitAcc, amount, true);
            updateAccountTotals(creditAcc, amount, false);

            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("journalEntryId", entryId);
            entry.put("debitGlCode", debitGlCode);
            entry.put("debitAccountName", debitAcc.get("name"));
            entry.put("creditGlCode", creditGlCode);
            entry.put("creditAccountName", creditAcc.get("name"));
            entry.put("amount", amount);
            entry.put("currency", currency);
            entry.put("referenceId", referenceId);
            entry.put("comments", comments);
            entry.put("createdAt", Instant.now().toString());

            journalEntries.add(entry);
            return new LinkedHashMap<>(entry);
        }

        private void updateAccountTotals(Map<String, Object> account, BigDecimal amount, boolean isDebit) {
            BigDecimal debits = (BigDecimal) account.get("totalDebits");
            BigDecimal credits = (BigDecimal) account.get("totalCredits");
            if (isDebit) {
                debits = debits.add(amount);
                account.put("totalDebits", debits);
            } else {
                credits = credits.add(amount);
                account.put("totalCredits", credits);
            }
            String type = (String) account.get("type");
            BigDecimal balance = "ASSET".equals(type) ? debits.subtract(credits) : credits.subtract(debits);
            account.put("balance", balance);
        }

        public synchronized Map<String, Object> depositToSavings(
                UUID clientUuid,
                BigDecimal amount,
                int clipsAdded,
                String currency,
                String invoiceId
        ) {
            Map<String, Object> savings = getOrCreateSavingsAccount(clientUuid, currency);
            String savingsId = (String) savings.get("savingsAccountId");

            sendFineractRequest(
                    "/savingsaccounts/" + savingsId + "/transactions?command=deposit",
                    "{\"transactionAmount\":" + amount + ",\"note\":\"Top-up via " + invoiceId + "\"}"
            );

            BigDecimal newBalance = ((BigDecimal) savings.get("balance")).add(amount);
            int newClips = ((Integer) savings.get("remainingClips")) + clipsAdded;
            BigDecimal unitPrice = newClips > 0
                    ? newBalance.divide(BigDecimal.valueOf(newClips), 2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;

            savings.put("balance", newBalance);
            savings.put("remainingClips", newClips);
            savings.put("clipUnitPrice", unitPrice);
            savings.put("updatedAt", Instant.now().toString());

            // Trin 2: Dobbelt bogholderi — Debiter Bank (1100) og krediter Klippekort-forpligtelser (2100)
            Map<String, Object> glEntry = postJournalEntry(
                    GL_ACCOUNT_BANK,
                    GL_ACCOUNT_PREPAID_CLIPS_LIABILITY,
                    amount,
                    currency,
                    invoiceId,
                    "Klippekort optankning (" + clipsAdded + " klip)"
            );

            Map<String, Object> result = new LinkedHashMap<>(savings);
            result.put("journalEntryId", glEntry.get("journalEntryId"));
            return result;
        }

        public synchronized Map<String, Object> withdrawFromSavings(
                UUID clientUuid,
                int clipsToUse,
                String appointmentUuid
        ) {
            Map<String, Object> savings = getOrCreateSavingsAccount(clientUuid, "DKK");
            int currentClips = (Integer) savings.get("remainingClips");
            BigDecimal currentBalance = (BigDecimal) savings.get("balance");

            if (currentClips < clipsToUse || currentBalance.compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalStateException("Insufficient prepaid clips or balance on Fineract savings account");
            }

            BigDecimal unitPrice = (BigDecimal) savings.get("clipUnitPrice");
            BigDecimal deduction = (currentClips == clipsToUse)
                    ? currentBalance
                    : unitPrice.multiply(BigDecimal.valueOf(clipsToUse));

            String savingsId = (String) savings.get("savingsAccountId");
            sendFineractRequest(
                    "/savingsaccounts/" + savingsId + "/transactions?command=withdrawal",
                    "{\"transactionAmount\":" + deduction + ",\"note\":\"Session clip consumption\"}"
            );

            int remainingClips = currentClips - clipsToUse;
            BigDecimal remainingBalance = currentBalance.subtract(deduction);
            savings.put("remainingClips", remainingClips);
            savings.put("balance", remainingBalance);
            savings.put("updatedAt", Instant.now().toString());

            // Trin 2: Dobbelt bogholderi — Debiter Klippekort-forpligtelser (2100) og indtægtsfør på Konsultationsomsætning (4100)
            Map<String, Object> glEntry = postJournalEntry(
                    GL_ACCOUNT_PREPAID_CLIPS_LIABILITY,
                    GL_ACCOUNT_CONSULTATION_REVENUE,
                    deduction,
                    (String) savings.get("currency"),
                    appointmentUuid,
                    "Klippekort forbrug (" + clipsToUse + " klip)"
            );

            Map<String, Object> result = new LinkedHashMap<>(savings);
            result.put("deductedAmount", deduction);
            result.put("journalEntryId", glEntry.get("journalEntryId"));
            return result;
        }

        public synchronized Map<String, Object> createInstallmentLoan(
                UUID clientUuid,
                String description,
                BigDecimal principalAmount,
                int installmentsCount,
                String currency
        ) {
            String loanId = "FIN-LOAN-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
            BigDecimal installmentAmount = principalAmount.divide(
                    BigDecimal.valueOf(installmentsCount), 2, RoundingMode.HALF_UP
            );

            sendFineractRequest(
                    "/loans",
                    "{\"clientId\":\"" + clientUuid + "\",\"principal\":" + principalAmount
                            + ",\"numberOfRepayments\":" + installmentsCount + "}"
            );

            // Trin 2: Dobbelt bogholderi — Debiter Debitorer (1200) og krediter Konsultationsomsætning (4100)
            Map<String, Object> glEntry = postJournalEntry(
                    GL_ACCOUNT_ACCOUNTS_RECEIVABLE,
                    GL_ACCOUNT_CONSULTATION_REVENUE,
                    principalAmount,
                    currency,
                    loanId,
                    "Oprettelse af afdragsordning: " + description
            );

            Map<String, Object> loan = new LinkedHashMap<>();
            loan.put("loanId", loanId);
            loan.put("clientUuid", clientUuid.toString());
            loan.put("description", description);
            loan.put("principalAmount", principalAmount);
            loan.put("remainingPrincipal", principalAmount);
            loan.put("installmentsCount", installmentsCount);
            loan.put("paidInstallments", 0);
            loan.put("installmentAmount", installmentAmount);
            loan.put("currency", currency);
            loan.put("status", "ACTIVE");
            loan.put("journalEntryId", glEntry.get("journalEntryId"));
            loan.put("createdAt", Instant.now().toString());

            loansById.put(loanId, loan);
            clientLoanIds.computeIfAbsent(clientUuid, k -> new ArrayList<>()).add(loanId);
            return new LinkedHashMap<>(loan);
        }

        public synchronized Map<String, Object> repayInstallmentLoan(
                String loanId,
                BigDecimal customAmount,
                String invoiceId
        ) {
            Map<String, Object> loan = loansById.get(loanId);
            if (loan == null) {
                throw new IllegalArgumentException("Fineract loan not found: " + loanId);
            }

            BigDecimal remaining = (BigDecimal) loan.get("remainingPrincipal");
            BigDecimal defaultRate = (BigDecimal) loan.get("installmentAmount");
            BigDecimal paymentAmount = customAmount != null ? customAmount : defaultRate.min(remaining);

            sendFineractRequest(
                    "/loans/" + loanId + "/transactions?command=repayment",
                    "{\"transactionAmount\":" + paymentAmount + ",\"externalId\":\"" + invoiceId + "\"}"
            );

            BigDecimal newRemaining = remaining.subtract(paymentAmount).max(BigDecimal.ZERO);
            int paidInstallments = ((Integer) loan.get("paidInstallments")) + 1;
            String status = newRemaining.compareTo(BigDecimal.ZERO) == 0 ? "CLOSED_OBLIGATIONS_MET" : "ACTIVE";

            loan.put("remainingPrincipal", newRemaining);
            loan.put("paidInstallments", paidInstallments);
            loan.put("status", status);

            // Trin 2: Dobbelt bogholderi — Debiter Bank (1100) og nedskriv Debitor-tilgodehavende (1200)
            Map<String, Object> glEntry = postJournalEntry(
                    GL_ACCOUNT_BANK,
                    GL_ACCOUNT_ACCOUNTS_RECEIVABLE,
                    paymentAmount,
                    (String) loan.get("currency"),
                    invoiceId,
                    "Afdrag på lån " + loanId + " (rate #" + paidInstallments + ")"
            );

            Map<String, Object> result = new LinkedHashMap<>(loan);
            result.put("paidAmount", paymentAmount);
            result.put("repaymentJournalEntryId", glEntry.get("journalEntryId"));
            return result;
        }

        public synchronized Map<String, Object> getOrCreateSavingsAccount(UUID clientUuid, String currency) {
            return savingsByClient.computeIfAbsent(clientUuid, uuid -> {
                String savingsId = "FIN-SAV-" + UUID.nameUUIDFromBytes(("fin-sav:" + uuid).getBytes(StandardCharsets.UTF_8))
                        .toString().substring(0, 8).toUpperCase();
                Map<String, Object> acc = new LinkedHashMap<>();
                acc.put("savingsAccountId", savingsId);
                acc.put("clientUuid", uuid.toString());
                acc.put("balance", BigDecimal.ZERO);
                acc.put("remainingClips", 0);
                acc.put("clipUnitPrice", BigDecimal.ZERO);
                acc.put("currency", currency);
                acc.put("updatedAt", Instant.now().toString());
                return acc;
            });
        }

        public synchronized Map<String, Object> getLoan(String loanId) {
            Map<String, Object> loan = loansById.get(loanId);
            return loan != null ? new LinkedHashMap<>(loan) : null;
        }

        public synchronized List<Map<String, Object>> getClientLoans(UUID clientUuid) {
            List<String> ids = clientLoanIds.getOrDefault(clientUuid, List.of());
            List<Map<String, Object>> result = new ArrayList<>();
            for (String id : ids) {
                result.add(new LinkedHashMap<>(loansById.get(id)));
            }
            return result;
        }

        public synchronized List<Map<String, Object>> getChartOfAccounts() {
            List<Map<String, Object>> list = new ArrayList<>();
            for (Map<String, Object> acc : glAccounts.values()) {
                list.add(new LinkedHashMap<>(acc));
            }
            return list;
        }

        public synchronized List<Map<String, Object>> getJournalEntries() {
            List<Map<String, Object>> list = new ArrayList<>();
            for (Map<String, Object> entry : journalEntries) {
                list.add(new LinkedHashMap<>(entry));
            }
            return list;
        }

        private void sendFineractRequest(String path, String jsonBody) {
            if (!remoteEnabled) {
                return;
            }
            try {
                String basicAuth = Base64.getEncoder()
                        .encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(fineractUrl + path))
                        .timeout(Duration.ofSeconds(3))
                        .header("Content-Type", "application/json")
                        .header("Fineract-Platform-TenantId", tenantId)
                        .header("Authorization", "Basic " + basicAuth)
                        .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                        .build();
                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() >= 400) {
                    throw new IllegalStateException("Fineract API returned HTTP " + response.statusCode());
                }
            } catch (IllegalStateException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException("Failed to communicate with Fineract REST API at " + fineractUrl, e);
            }
        }
    }

    @Service
    public static class KillBillClient {

        @Value("${killbill.url:http://killbill:8080}")
        private String killbillUrl;

        @Value("${killbill.api-key:nordic-mind-key}")
        private String apiKey;

        @Value("${killbill.api-secret:nordic-mind-secret}")
        private String apiSecret;

        @Value("${killbill.username:admin}")
        private String username;

        @Value("${killbill.password:password}")
        private String password;

        @Value("${finance.remote.enabled:false}")
        private boolean remoteEnabled;

        private final HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();

        private final Map<UUID, Map<String, Object>> accountsByClient = new ConcurrentHashMap<>();
        private final Map<String, Map<String, Object>> invoicesById = new ConcurrentHashMap<>();
        private final Map<UUID, List<String>> clientInvoiceIds = new ConcurrentHashMap<>();
        private final Map<UUID, List<Map<String, Object>>> subscriptionsByClient = new ConcurrentHashMap<>();

        public synchronized void resetState() {
            accountsByClient.clear();
            invoicesById.clear();
            clientInvoiceIds.clear();
            subscriptionsByClient.clear();
        }

        public void setRemoteConfiguration(String url, boolean enabled) {
            this.killbillUrl = url;
            this.remoteEnabled = enabled;
        }

        public synchronized Map<String, Object> ensureAccount(UUID clientUuid, String currency, String createdBy) {
            Map<String, Object> existing = accountsByClient.get(clientUuid);
            if (existing != null) {
                return existing;
            }
            String accountId = UUID.nameUUIDFromBytes(("kb-account:" + clientUuid).getBytes(StandardCharsets.UTF_8)).toString();
            Map<String, Object> account = new LinkedHashMap<>();
            account.put("accountId", accountId);
            account.put("externalKey", clientUuid.toString());
            account.put("currency", currency);
            account.put("createdAt", Instant.now().toString());

            sendKillBillRequest(
                    "/1.0/kb/accounts",
                    "{\"accountId\":\"" + accountId + "\",\"externalKey\":\"" + clientUuid + "\",\"currency\":\"" + currency + "\"}",
                    createdBy
            );

            accountsByClient.put(clientUuid, account);
            return account;
        }

        public synchronized Map<String, Object> createInvoiceAndCharge(
                UUID clientUuid,
                String description,
                BigDecimal amount,
                String currency,
                boolean payImmediately,
                String appointmentUuid,
                String createdBy
        ) {
            Map<String, Object> account = ensureAccount(clientUuid, currency, createdBy);
            String invoiceId = "KB-INV-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
            String status = payImmediately ? "PAID" : "COMMITTED";
            String paymentId = payImmediately ? "KB-PAY-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase() : null;

            sendKillBillRequest(
                    "/1.0/kb/invoices/charges/" + account.get("accountId") + "?autoCommit=true",
                    "[{\"amount\":" + amount + ",\"currency\":\"" + currency + "\",\"description\":\"" + description + "\"}]",
                    createdBy
            );

            if (payImmediately) {
                sendKillBillRequest(
                        "/1.0/kb/invoices/" + invoiceId + "/payments?externalPayment=true",
                        "{\"accountId\":\"" + account.get("accountId") + "\",\"purchasedAmount\":" + amount + "}",
                        createdBy
                );
            }

            Map<String, Object> invoice = new LinkedHashMap<>();
            invoice.put("invoiceId", invoiceId);
            invoice.put("accountId", account.get("accountId"));
            invoice.put("clientUuid", clientUuid.toString());
            invoice.put("description", description);
            invoice.put("amount", amount);
            invoice.put("refundedAmount", BigDecimal.ZERO);
            invoice.put("currency", currency);
            invoice.put("status", status);
            invoice.put("paymentId", paymentId);
            invoice.put("appointmentUuid", appointmentUuid);
            invoice.put("createdAt", Instant.now().toString());

            invoicesById.put(invoiceId, invoice);
            clientInvoiceIds.computeIfAbsent(clientUuid, k -> new ArrayList<>()).add(invoiceId);
            return new LinkedHashMap<>(invoice);
        }

        public synchronized Map<String, Object> refundInvoice(
                String invoiceId,
                BigDecimal refundAmount,
                String reason,
                String createdBy
        ) {
            Map<String, Object> invoice = invoicesById.get(invoiceId);
            if (invoice == null) {
                throw new IllegalArgumentException("Kill Bill invoice not found: " + invoiceId);
            }

            BigDecimal originalAmount = (BigDecimal) invoice.get("amount");
            BigDecimal effectiveRefund = refundAmount != null ? refundAmount : originalAmount;
            String creditId = "KB-CRD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();

            sendKillBillRequest(
                    "/1.0/kb/credits",
                    "[{\"invoiceId\":\"" + invoiceId + "\",\"amount\":" + effectiveRefund + ",\"description\":\"" + reason + "\"}]",
                    createdBy
            );

            invoice.put("refundedAmount", effectiveRefund);
            invoice.put("status", "REFUNDED");
            invoice.put("creditNoteId", creditId);
            invoice.put("refundReason", reason);

            return new LinkedHashMap<>(invoice);
        }

        public synchronized Map<String, Object> createSubscription(
                UUID clientUuid,
                String planName,
                BigDecimal monthlyAmount,
                String currency,
                String createdBy
        ) {
            Map<String, Object> account = ensureAccount(clientUuid, currency, createdBy);
            String subscriptionId = "KB-SUB-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();

            sendKillBillRequest(
                    "/1.0/kb/subscriptions",
                    "{\"accountId\":\"" + account.get("accountId") + "\",\"planName\":\"" + planName + "\"}",
                    createdBy
            );

            Map<String, Object> initialInvoice = createInvoiceAndCharge(
                    clientUuid,
                    "Abonnement (" + planName + ") - 1. periode",
                    monthlyAmount,
                    currency,
                    true,
                    null,
                    createdBy
            );

            Map<String, Object> subscription = new LinkedHashMap<>();
            subscription.put("subscriptionId", subscriptionId);
            subscription.put("accountId", account.get("accountId"));
            subscription.put("clientUuid", clientUuid.toString());
            subscription.put("planName", planName);
            subscription.put("monthlyAmount", monthlyAmount);
            subscription.put("currency", currency);
            subscription.put("status", "ACTIVE");
            subscription.put("initialInvoiceId", initialInvoice.get("invoiceId"));
            subscription.put("createdAt", Instant.now().toString());

            subscriptionsByClient.computeIfAbsent(clientUuid, k -> new ArrayList<>()).add(subscription);
            return new LinkedHashMap<>(subscription);
        }

        public synchronized void cancelSubscription(UUID clientUuid, String subscriptionId, String createdBy) {
            if (subscriptionId == null || subscriptionId.isBlank()) {
                return;
            }
            sendKillBillRequest(
                    "/1.0/kb/subscriptions/" + subscriptionId + "/block",
                    "{\"billingPolicy\":\"IMMEDIATE\"}",
                    createdBy
            );
            for (Map<String, Object> sub : subscriptionsByClient.getOrDefault(clientUuid, List.of())) {
                if (subscriptionId.equals(sub.get("subscriptionId"))) {
                    sub.put("status", "CANCELLED");
                }
            }
        }

        public synchronized Map<String, Object> getInvoice(String invoiceId) {
            Map<String, Object> inv = invoicesById.get(invoiceId);
            return inv != null ? new LinkedHashMap<>(inv) : null;
        }

        public synchronized List<Map<String, Object>> getClientInvoices(UUID clientUuid) {
            List<String> ids = clientInvoiceIds.getOrDefault(clientUuid, List.of());
            List<Map<String, Object>> result = new ArrayList<>();
            for (String id : ids) {
                result.add(new LinkedHashMap<>(invoicesById.get(id)));
            }
            return result;
        }

        public synchronized List<Map<String, Object>> getClientSubscriptions(UUID clientUuid) {
            List<Map<String, Object>> subs = subscriptionsByClient.getOrDefault(clientUuid, List.of());
            List<Map<String, Object>> result = new ArrayList<>();
            for (Map<String, Object> s : subs) {
                result.add(new LinkedHashMap<>(s));
            }
            return result;
        }

        public synchronized List<Map<String, Object>> getAllInvoices() {
            List<Map<String, Object>> result = new ArrayList<>(invoicesById.size());
            for (Map<String, Object> inv : invoicesById.values()) {
                result.add(new LinkedHashMap<>(inv));
            }
            return result;
        }

        private void sendKillBillRequest(String path, String jsonBody, String createdBy) {
            if (!remoteEnabled) {
                return;
            }
            try {
                String basicAuth = Base64.getEncoder()
                        .encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(killbillUrl + path))
                        .timeout(Duration.ofSeconds(3))
                        .header("Content-Type", "application/json")
                        .header("Authorization", "Basic " + basicAuth)
                        .header("X-Killbill-ApiKey", apiKey)
                        .header("X-Killbill-ApiSecret", apiSecret)
                        .header("X-Killbill-CreatedBy", createdBy)
                        .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                        .build();
                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() >= 400) {
                    throw new IllegalStateException("Kill Bill API returned HTTP " + response.statusCode());
                }
            } catch (IllegalStateException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException("Failed to communicate with Kill Bill REST API at " + killbillUrl, e);
            }
        }
    }

    /**
     * In-process spejl af det standalone Kill Bill OSGi-plugin ({@code com.platform.killbill.vipps-mobilepay-plugin}),
     * der kalder Vipps MobilePay Recurring Payments v3 & ePayment v1 direkte og router betalinger til
     * hardcodede IBAN/MSN destinationer fra Docker Secrets for Therapist- og Management-adgang.
     */
    @Service
    public static class VippsMobilePayOsgiPlugin {

        public static final String BUNDLE_SYMBOLIC_NAME = "com.platform.killbill.vipps-mobilepay-plugin";
        public static final String BUNDLE_VERSION = "1.0.0";
        private static final Pattern RAW_PAN_PATTERN = Pattern.compile(".*\\d{12,19}.*");
        private static final Pattern JSON_TOKEN_PATTERN = Pattern.compile("\"access_token\"\\s*:\\s*\"([^\"]+)\"");
        private static final Pattern JSON_AGREEMENT_ID_PATTERN = Pattern.compile("\"agreementId\"\\s*:\\s*\"([^\"]+)\"");
        private static final Pattern JSON_CHARGE_ID_PATTERN = Pattern.compile("\"chargeId\"\\s*:\\s*\"([^\"]+)\"");
        private static final Pattern JSON_REFERENCE_PATTERN = Pattern.compile("\"reference\"\\s*:\\s*\"([^\"]+)\"");
        private static final Pattern JSON_CONFIRMATION_URL_PATTERN = Pattern.compile("\"vippsConfirmationUrl\"\\s*:\\s*\"([^\"]+)\"");
        private static final Pattern JSON_REDIRECT_URL_PATTERN = Pattern.compile("\"redirectUrl\"\\s*:\\s*\"([^\"]+)\"");

        @Value("${vipps.api.base.url:${vipps_api_base_url:https://api.vipps.no}}")
        private String apiBaseUrl = "https://api.vipps.no";

        @Value("${vipps.merchant.name:${vipps_merchant_name:73N37}}")
        private String merchantName = "73N37";

        @Value("${vipps.merchant.cvr:${vipps_merchant_cvr:46688244}}")
        private String merchantCvr = "46688244";

        @Value("${vipps.merchant.serial.number:${vipps_merchant_serial_number:}}")
        private String singleMerchantSerialNumber = "";

        @Value("${vipps.public.base.url:${vipps_public_base_url:https://73n37.dk}}")
        private String publicBaseUrl = "https://73n37.dk";

        @Value("${vipps.client.id:${vipps_client_id:vipps-sandbox-client-id}}")
        private String clientId = "vipps-sandbox-client-id";

        @Value("${vipps.client.secret:${vipps_client_secret:vipps-sandbox-client-secret}}")
        private String clientSecret = "vipps-sandbox-client-secret";

        @Value("${vipps.subscription.key:${vipps_subscription_key:vipps-sandbox-ocp-apim-key}}")
        private String subscriptionKey = "vipps-sandbox-ocp-apim-key";

        @Value("${vipps.therapist.payout.iban:${vipps_therapist_payout_iban:DK8130000012345678}}")
        private String therapistPayoutIban = "DK8130000012345678";

        @Value("${vipps.therapist.vipps.msn:${vipps_therapist_vipps_msn:700101}}")
        private String therapistVippsMsn = "700101";

        @Value("${vipps.management.payout.iban:${vipps_management_payout_iban:DK9230000087654321}}")
        private String managementPayoutIban = "DK9230000087654321";

        @Value("${vipps.management.vipps.msn:${vipps_management_vipps_msn:700202}}")
        private String managementVippsMsn = "700202";

        @Value("${vipps.clinic.default.iban:${vipps_clinic_default_iban:DK5000400440116243}}")
        private String clinicDefaultIban = "DK5000400440116243";

        @Value("${vipps.clinic.default.msn:${vipps_clinic_default_msn:700000}}")
        private String clinicDefaultMsn = "700000";

        @Value("${vipps.remote.enabled:${vipps_remote_enabled:false}}")
        private boolean remoteEnabled = false;

        private final HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        private final Map<String, Map<String, Object>> agreementsById = new ConcurrentHashMap<>();
        private final Map<UUID, List<String>> clientAgreementIds = new ConcurrentHashMap<>();
        private final Map<UUID, List<String>> upgradedRolesByUser = new ConcurrentHashMap<>();

        public synchronized void resetState() {
            agreementsById.clear();
            clientAgreementIds.clear();
            upgradedRolesByUser.clear();
        }

        public void setRemoteConfiguration(String baseUrl, boolean enabled) {
            this.apiBaseUrl = baseUrl;
            this.remoteEnabled = enabled;
        }

        public void setSingleMerchantSerialNumber(String singleMsn) {
            this.singleMerchantSerialNumber = singleMsn == null ? "" : singleMsn.trim();
        }

        private String resolveEffectiveMsn(String tierMsn) {
            return singleMerchantSerialNumber.isBlank() ? tierMsn : singleMerchantSerialNumber;
        }

        public synchronized boolean hasPlatformAccess(UUID userUuid) {
            return !upgradedRolesByUser.getOrDefault(userUuid, List.of()).isEmpty();
        }

        public synchronized List<String> getGrantedRoles(UUID userUuid) {
            return new ArrayList<>(upgradedRolesByUser.getOrDefault(userUuid, List.of()));
        }

        public synchronized Map<String, Object> getPublicConfig(UUID userUuid) {
            Map<String, Object> therapistTier = new LinkedHashMap<>();
            therapistTier.put("productType", "THERAPIST_ACCESS");
            therapistTier.put("planName", "Therapist-adgang");
            therapistTier.put("amountDkk", PRICE_THERAPIST_ACCESS_DKK);
            therapistTier.put("payoutIban", therapistPayoutIban);
            therapistTier.put("vippsMsn", resolveEffectiveMsn(therapistVippsMsn));
            therapistTier.put("glAccount", GL_ACCOUNT_PLATFORM_ACCESS_REVENUE);
            therapistTier.put("grantedRole", "THERAPIST");

            Map<String, Object> managementTier = new LinkedHashMap<>();
            managementTier.put("productType", "MANAGEMENT_ACCESS");
            managementTier.put("planName", "Management-adgang");
            managementTier.put("amountDkk", PRICE_MANAGEMENT_ACCESS_DKK);
            managementTier.put("payoutIban", managementPayoutIban);
            managementTier.put("vippsMsn", resolveEffectiveMsn(managementVippsMsn));
            managementTier.put("glAccount", GL_ACCOUNT_PLATFORM_ACCESS_REVENUE);
            managementTier.put("grantedRole", "ADMIN");

            Map<String, Object> cfg = new LinkedHashMap<>();
            cfg.put("bundleSymbolicName", BUNDLE_SYMBOLIC_NAME);
            cfg.put("bundleVersion", BUNDLE_VERSION);
            cfg.put("pluginName", "killbill-vipps-mobilepay");
            cfg.put("apiBaseUrl", apiBaseUrl);
            cfg.put("merchantName", merchantName);
            cfg.put("merchantCvr", merchantCvr);
            cfg.put("remoteEnabled", remoteEnabled);
            cfg.put("clinicPayoutIban", clinicDefaultIban);
            cfg.put("clinicVippsMsn", resolveEffectiveMsn(clinicDefaultMsn));
            cfg.put("singleSessionAmountDkk", PRICE_SINGLE_SESSION_DKK);
            cfg.put("subscriptionAmountDkk", PRICE_SUBSCRIPTION_DKK);
            cfg.put("clipCardAmountDkk", PRICE_CLIP_CARD_DKK);
            cfg.put("tiers", Map.of("THERAPIST_ACCESS", therapistTier, "MANAGEMENT_ACCESS", managementTier));
            cfg.put("grantedRoles", getGrantedRoles(userUuid));
            cfg.put("agreements", getClientAgreements(userUuid));
            return cfg;
        }

        public synchronized List<Map<String, Object>> getClientAgreements(UUID clientUuid) {
            List<String> ids = clientAgreementIds.getOrDefault(clientUuid, List.of());
            List<Map<String, Object>> result = new ArrayList<>(ids.size());
            for (String id : ids) {
                result.add(new LinkedHashMap<>(agreementsById.get(id)));
            }
            return result;
        }

        public synchronized Map<String, Object> getAgreement(String agreementId) {
            Map<String, Object> agreement = agreementsById.get(agreementId);
            return agreement != null ? new LinkedHashMap<>(agreement) : null;
        }

        public synchronized void attachCommitHash(String agreementId, String commitHash) {
            Map<String, Object> agreement = agreementsById.get(agreementId);
            if (agreement != null) {
                agreement.put("gitCommitHash", commitHash);
            }
        }

        public record CheckoutPlanSpec(
                String productType,
                String planName,
                BigDecimal amount,
                boolean recurring,
                String glCreditAccount,
                String payoutIban,
                String vippsMsn,
                String grantedRole,
                String keycloakRealmRole
        ) {}

        public CheckoutPlanSpec resolveSpec(String rawProductType, BigDecimal requestedAmount, String customPlanName) {
            String type = rawProductType == null ? "" : rawProductType.trim().toUpperCase(Locale.ROOT);
            return switch (type) {
                case "THERAPIST_ACCESS" -> new CheckoutPlanSpec(
                        "THERAPIST_ACCESS", "Therapist-adgang", PRICE_THERAPIST_ACCESS_DKK,
                        true, GL_ACCOUNT_PLATFORM_ACCESS_REVENUE, therapistPayoutIban, resolveEffectiveMsn(therapistVippsMsn), "THERAPIST", "therapist"
                );
                case "MANAGEMENT_ACCESS" -> new CheckoutPlanSpec(
                        "MANAGEMENT_ACCESS", "Management-adgang", PRICE_MANAGEMENT_ACCESS_DKK,
                        true, GL_ACCOUNT_PLATFORM_ACCESS_REVENUE, managementPayoutIban, resolveEffectiveMsn(managementVippsMsn), "ADMIN", "admin"
                );
                case "SUBSCRIPTION" -> new CheckoutPlanSpec(
                        "SUBSCRIPTION", customPlanName, requestedAmount,
                        true, GL_ACCOUNT_SUBSCRIPTION_REVENUE, clinicDefaultIban, resolveEffectiveMsn(clinicDefaultMsn), null, null
                );
                case "CLIP_CARD" -> new CheckoutPlanSpec(
                        "CLIP_CARD", customPlanName, requestedAmount,
                        false, GL_ACCOUNT_PREPAID_CLIPS_LIABILITY, clinicDefaultIban, resolveEffectiveMsn(clinicDefaultMsn), null, null
                );
                case "SESSION_INVOICE" -> new CheckoutPlanSpec(
                        "SESSION_INVOICE", customPlanName, requestedAmount,
                        false, GL_ACCOUNT_CONSULTATION_REVENUE, clinicDefaultIban, resolveEffectiveMsn(clinicDefaultMsn), null, null
                );
                default -> throw ErrorCode.BAD_REQUEST.toException("Unsupported Vipps productType: " + rawProductType);
            };
        }

        public String validateAndMaskInstrument(String rawMethod, Map<String, Object> payload) {
            String method = rawMethod == null ? "MOBILEPAY" : rawMethod.trim().toUpperCase(Locale.ROOT);
            if ("MOBILEPAY".equals(method)) {
                String digits = String.valueOf(payload.getOrDefault("phoneNumber", "")).replaceAll("[^0-9]", "");
                ErrorCode.BAD_REQUEST.require(digits.length() >= 8, "Valid MobilePay phone number (min 8 digits) is required");
                return "Vipps MobilePay (•••" + digits.substring(digits.length() - 4) + ")";
            }
            ErrorCode.BAD_REQUEST.require("CREDIT_CARD".equals(method), "Unsupported paymentMethod: " + method);
            String token = String.valueOf(payload.getOrDefault("cardToken", "")).trim();
            ErrorCode.BAD_REQUEST.require(!token.isEmpty(), "Tokenized cardToken is required");
            String compactToken = token.replaceAll("[\\s-]", "");
            ErrorCode.BAD_REQUEST.require(!RAW_PAN_PATTERN.matcher(compactToken).matches(), "Raw card PAN must never be sent to backend");
            String last4 = String.valueOf(payload.getOrDefault("cardLast4", "")).trim();
            ErrorCode.BAD_REQUEST.require(last4.matches("\\d{4}"), "Valid 4-digit cardLast4 is required");
            String brand = String.valueOf(payload.getOrDefault("cardBrand", "VISA")).trim().toUpperCase(Locale.ROOT);
            return "Kreditkort (" + brand + " •••• " + last4 + ")";
        }

        public synchronized Map<String, Object> executeGatewayPayment(
                UUID clientUuid,
                CheckoutPlanSpec spec,
                String paymentMethod,
                String maskedInstrument,
                String currency,
                String subscriptionId,
                String rawPhoneNumber
        ) {
            long minorUnits = spec.amount().multiply(BigDecimal.valueOf(100)).longValue();
            String gatewayRef;
            String chargeId;
            String redirectUrl;
            String redirectBase = sanitizeJson(publicBaseUrl).replaceAll("/+$", "");
            String cleanPlanName = sanitizeJson(spec.planName());
            String cleanCurrency = sanitizeJson(currency);
            String cleanDesc = sanitizeJson(merchantName) + " (CVR " + sanitizeJson(merchantCvr) + ") (" + sanitizeJson(spec.payoutIban()) + ")";

            if (spec.recurring()) {
                String msisdn = normalizeMsisdn(rawPhoneNumber);
                String agreementBody = "{"
                        + "\"pricing\":{\"type\":\"LEGACY\",\"amount\":" + minorUnits + ",\"currency\":\"" + cleanCurrency + "\"},"
                        + "\"interval\":{\"unit\":\"MONTH\",\"count\":1},"
                        + "\"merchantRedirectUrl\":\"" + redirectBase + "/vipps/callback\","
                        + "\"merchantAgreementUrl\":\"" + redirectBase + "/da/dashboard\","
                        + "\"productName\":\"" + cleanPlanName + "\","
                        + "\"productDescription\":\"" + cleanDesc + "\","
                        + "\"initialCharge\":{\"amount\":" + minorUnits + ",\"currency\":\"" + cleanCurrency + "\",\"description\":\"" + cleanPlanName + "\",\"transactionType\":\"DIRECT_CAPTURE\"},"
                        + "\"phoneNumber\":\"" + msisdn + "\","
                        + "\"scope\":\"name address email phoneNumber\""
                        + "}";
                String agrRes = sendVippsHttp("POST", "/recurring/v3/agreements", spec.vippsMsn(), agreementBody);
                String agreementId = extractJsonField(JSON_AGREEMENT_ID_PATTERN, agrRes, "AGR-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
                chargeId = extractJsonField(JSON_CHARGE_ID_PATTERN, agrRes, null);
                redirectUrl = extractJsonField(JSON_CONFIRMATION_URL_PATTERN, agrRes, null);
                if (chargeId == null) {
                    String chargeBody = "{\"amount\":" + minorUnits + ",\"currency\":\"" + cleanCurrency + "\",\"transactionType\":\"DIRECT_CAPTURE\",\"description\":\"" + cleanPlanName + "\",\"due\":\"" + LocalDate.now().plusDays(1) + "\",\"retryDays\":2}";
                    String chargeRes = sendVippsHttp("POST", "/recurring/v3/agreements/" + agreementId + "/charges", spec.vippsMsn(), chargeBody);
                    chargeId = extractJsonField(JSON_CHARGE_ID_PATTERN, chargeRes, "CHG-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
                }

                Map<String, Object> agreement = new LinkedHashMap<>();
                agreement.put("agreementId", agreementId);
                agreement.put("subscriptionId", subscriptionId);
                agreement.put("clientUuid", clientUuid.toString());
                agreement.put("productType", spec.productType());
                agreement.put("planName", spec.planName());
                agreement.put("amountDkk", spec.amount());
                agreement.put("currency", currency);
                agreement.put("paymentMethod", paymentMethod);
                agreement.put("maskedInstrument", maskedInstrument);
                agreement.put("payoutIban", spec.payoutIban());
                agreement.put("vippsMsn", spec.vippsMsn());
                agreement.put("glCreditAccount", spec.glCreditAccount());
                agreement.put("grantedRole", spec.grantedRole());
                agreement.put("keycloakRealmRole", spec.keycloakRealmRole());
                agreement.put("status", "ACTIVE");
                agreement.put("chargeCount", 1);
                agreement.put("lastChargeId", chargeId);
                agreement.put("createdAt", Instant.now().toString());
                agreementsById.put(agreementId, agreement);
                clientAgreementIds.computeIfAbsent(clientUuid, k -> new ArrayList<>()).add(agreementId);
                gatewayRef = agreementId;
            } else {
                String epayRef = "EPAY-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
                String vippsMethod = "CREDIT_CARD".equalsIgnoreCase(paymentMethod) ? "CARD" : "WALLET";
                String customerJson = "WALLET".equals(vippsMethod)
                        ? "\"customer\":{\"phoneNumber\":\"" + normalizeMsisdn(rawPhoneNumber) + "\"},"
                        : "";
                String epayBody = "{"
                        + "\"amount\":{\"currency\":\"" + cleanCurrency + "\",\"value\":" + minorUnits + "},"
                        + customerJson
                        + "\"paymentMethod\":{\"type\":\"" + vippsMethod + "\"},"
                        + "\"reference\":\"" + epayRef + "\","
                        + "\"userFlow\":\"WEB_REDIRECT\","
                        + "\"returnUrl\":\"" + redirectBase + "/vipps/callback\","
                        + "\"paymentDescription\":\"" + cleanPlanName + " (" + sanitizeJson(maskedInstrument) + " -> " + sanitizeJson(spec.payoutIban()) + ")\""
                        + "}";
                String epayRes = sendVippsHttp("POST", "/epayment/v1/payments", spec.vippsMsn(), epayBody);
                gatewayRef = extractJsonField(JSON_REFERENCE_PATTERN, epayRes, epayRef);
                chargeId = gatewayRef;
                redirectUrl = extractJsonField(JSON_REDIRECT_URL_PATTERN, epayRes, null);
            }

            if (spec.grantedRole() != null) {
                upgradedRolesByUser.computeIfAbsent(clientUuid, k -> new ArrayList<>()).add(spec.grantedRole());
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("pluginName", "killbill-vipps-mobilepay");
            result.put("bundleSymbolicName", BUNDLE_SYMBOLIC_NAME);
            result.put("agreementId", spec.recurring() ? gatewayRef : null);
            result.put("vippsReferenceId", gatewayRef);
            result.put("chargeId", chargeId);
            result.put("redirectUrl", redirectUrl);
            result.put("merchantName", merchantName);
            result.put("merchantCvr", merchantCvr);
            result.put("apiBaseUrl", apiBaseUrl);
            result.put("payoutIban", spec.payoutIban());
            result.put("vippsMsn", spec.vippsMsn());
            result.put("grantedRole", spec.grantedRole());
            result.put("keycloakRealmRole", spec.keycloakRealmRole());
            return result;
        }

        public synchronized Map<String, Object> chargeRecurringAgreement(String agreementId) {
            Map<String, Object> agreement = agreementsById.get(agreementId);
            ErrorCode.NOT_FOUND.require(agreement != null, "Vipps agreement not found: " + agreementId);
            ErrorCode.BAD_REQUEST.require("ACTIVE".equals(agreement.get("status")), "Cannot charge stopped Vipps agreement: " + agreementId);

            BigDecimal amount = (BigDecimal) agreement.get("amountDkk");
            String chargeBody = "{"
                    + "\"amount\":" + amount.multiply(BigDecimal.valueOf(100)).longValue() + ","
                    + "\"currency\":\"" + sanitizeJson(String.valueOf(agreement.get("currency"))) + "\","
                    + "\"transactionType\":\"DIRECT_CAPTURE\","
                    + "\"description\":\"" + sanitizeJson(String.valueOf(agreement.get("planName"))) + "\","
                    + "\"due\":\"" + LocalDate.now().plusDays(1) + "\","
                    + "\"retryDays\":2"
                    + "}";
            String chargeRes = sendVippsHttp("POST", "/recurring/v3/agreements/" + agreementId + "/charges",
                    (String) agreement.get("vippsMsn"),
                    chargeBody);
            String chargeId = extractJsonField(JSON_CHARGE_ID_PATTERN, chargeRes, "CHG-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());

            agreement.put("chargeCount", ((Integer) agreement.get("chargeCount")) + 1);
            agreement.put("lastChargeId", chargeId);
            return new LinkedHashMap<>(agreement);
        }

        public synchronized Map<String, Object> cancelAgreement(String agreementId) {
            Map<String, Object> agreement = agreementsById.get(agreementId);
            ErrorCode.NOT_FOUND.require(agreement != null, "Vipps agreement not found: " + agreementId);

            sendVippsHttp("PATCH", "/recurring/v3/agreements/" + agreementId,
                    (String) agreement.get("vippsMsn"),
                    "{\"status\":\"STOPPED\"}");
            agreement.put("status", "STOPPED");
            return new LinkedHashMap<>(agreement);
        }

        static String normalizeMsisdn(String phone) {
            if (phone == null || phone.isBlank()) {
                return "4520123456";
            }
            String digits = phone.replaceAll("[^0-9]", "");
            return digits.length() == 8 ? "45" + digits : digits;
        }

        static String extractJsonField(Pattern pattern, String body, String fallback) {
            if (body == null) {
                return fallback;
            }
            Matcher matcher = pattern.matcher(body);
            return matcher.find() ? matcher.group(1) : fallback;
        }

        static String sanitizeJson(String value) {
            return value == null ? "" : value.replace("\"", "").replace("\\", "");
        }

        private String sendVippsHttp(String method, String path, String merchantSerialNumber, String jsonBody) {
            if (!remoteEnabled) {
                return null;
            }
            try {
                String systemName = "EduJournal-" + sanitizeJson(merchantName);
                HttpRequest tokenReq = HttpRequest.newBuilder()
                        .uri(URI.create(apiBaseUrl + "/accesstoken/get"))
                        .timeout(Duration.ofSeconds(3))
                        .header("client_id", clientId)
                        .header("client_secret", clientSecret)
                        .header("Ocp-Apim-Subscription-Key", subscriptionKey)
                        .header("Merchant-Serial-Number", merchantSerialNumber)
                        .header("Vipps-System-Name", systemName)
                        .header("Vipps-System-Version", "1.0.0")
                        .header("Vipps-System-Plugin-Name", BUNDLE_SYMBOLIC_NAME)
                        .header("Vipps-System-Plugin-Version", BUNDLE_VERSION)
                        .POST(HttpRequest.BodyPublishers.noBody())
                        .build();
                HttpResponse<String> tokenRes = httpClient.send(tokenReq, HttpResponse.BodyHandlers.ofString());
                if (tokenRes.statusCode() >= 400) {
                    throw new IllegalStateException("Vipps token endpoint returned HTTP " + tokenRes.statusCode());
                }
                String accessToken = extractJsonField(JSON_TOKEN_PATTERN, tokenRes.body(), "sandbox-bearer-token");
                HttpRequest apiReq = HttpRequest.newBuilder()
                        .uri(URI.create(apiBaseUrl + path))
                        .timeout(Duration.ofSeconds(3))
                        .header("Authorization", "Bearer " + accessToken)
                        .header("Content-Type", "application/json")
                        .header("Ocp-Apim-Subscription-Key", subscriptionKey)
                        .header("Merchant-Serial-Number", merchantSerialNumber)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .header("Vipps-System-Name", systemName)
                        .header("Vipps-System-Version", "1.0.0")
                        .header("Vipps-System-Plugin-Name", BUNDLE_SYMBOLIC_NAME)
                        .header("Vipps-System-Plugin-Version", BUNDLE_VERSION)
                        .method(method, HttpRequest.BodyPublishers.ofString(jsonBody))
                        .build();
                HttpResponse<String> apiRes = httpClient.send(apiReq, HttpResponse.BodyHandlers.ofString());
                if (apiRes.statusCode() >= 400) {
                    throw new IllegalStateException("Vipps API returned HTTP " + apiRes.statusCode());
                }
                return apiRes.body();
            } catch (IllegalStateException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException("Failed to communicate with Vipps MobilePay API at " + apiBaseUrl, e);
            }
        }
    }

    // =========================================================================
    // 4. DOMAIN SERVICES (Package-Private)
    // =========================================================================

    @Service
    static class FinanceService {

        private final KillBillClient killBillClient;
        private final FineractClient fineractClient;
        private final FinanceGitService financeGitService;
        private final VippsMobilePayOsgiPlugin vippsPlugin;
        private final Map<String, String> invoiceCommitHashes = new ConcurrentHashMap<>();

        FinanceService(
                KillBillClient killBillClient,
                FineractClient fineractClient,
                FinanceGitService financeGitService,
                VippsMobilePayOsgiPlugin vippsPlugin
        ) {
            this.killBillClient = killBillClient;
            this.fineractClient = fineractClient;
            this.financeGitService = financeGitService;
            this.vippsPlugin = vippsPlugin;
        }

        public synchronized void resetAll() {
            killBillClient.resetState();
            fineractClient.initChartOfAccounts();
            vippsPlugin.resetState();
            invoiceCommitHashes.clear();
        }

        public FinanceInvoiceItemDto billSingleSession(SessionBillingRequestDto payload, Authentication auth) {
            UUID clientUuid = parseUuid(payload != null ? payload.clientUuid() : null, "clientUuid");
            requireClientSelfOrTherapist(clientUuid, auth);

            BigDecimal rawAmount = payload.amount() != null ? payload.amount() : payload.amountGrossDkk();
            BigDecimal amount = requirePositiveAmount(rawAmount, "amount");
            String currency = parseString(payload.currency(), "DKK");
            String description = parseString(payload.description(), "Klinisk Terapisession");
            String appointmentUuid = parseString(payload.appointmentUuid(), null);
            String clinicalCommitHash = parseString(payload.clinicalCommitHash(), appointmentUuid);
            boolean payImmediately = payload.payImmediately() == null || payload.payImmediately();
            String authorName = extractAuthorName(auth);

            Map<String, Object> invoice = killBillClient.createInvoiceAndCharge(
                    clientUuid,
                    description,
                    amount,
                    currency,
                    payImmediately,
                    appointmentUuid,
                    authorName
            );
            String invoiceId = (String) invoice.get("invoiceId");

            Map<String, Object> invoiceGl = fineractClient.postJournalEntry(
                    "1200",
                    "4100",
                    amount,
                    currency,
                    invoiceId,
                    "Fakturering af session: " + description
            );

            String settlementJournalEntryId = null;
            if (payImmediately) {
                Map<String, Object> paymentGl = fineractClient.postJournalEntry(
                        "1100",
                        "1200",
                        amount,
                        currency,
                        invoiceId,
                        "Betaling af faktura " + invoiceId
                );
                settlementJournalEntryId = (String) paymentGl.get("journalEntryId");
            }

            String markdown = "- **Kill Bill Faktura:** `" + invoiceId + "` (" + invoice.get("status") + ")\n"
                    + "- **Beløb:** " + amount + " " + currency + "\n"
                    + "- **Fineract Bogføring:** `" + invoiceGl.get("journalEntryId") + "` (Debet 1200 / Kredit 4100)";

            String commitHash = financeGitService.commitFinancialVoucher(
                    clientUuid,
                    "SESSION_INVOICE",
                    description + " - " + amount + " " + currency,
                    markdown,
                    authorName,
                    clinicalCommitHash
            );
            invoiceCommitHashes.put(invoiceId, commitHash);

            return toInvoiceItemDto(
                    invoice,
                    amount,
                    (String) invoiceGl.get("journalEntryId"),
                    settlementJournalEntryId,
                    null,
                    null,
                    commitHash
            );
        }

        public FinanceInvoiceItemDto refundInvoice(String invoiceId, RefundInvoiceRequestDto payload, Authentication auth) {
            requireTherapist(auth);
            Map<String, Object> existing = killBillClient.getInvoice(invoiceId);
            ErrorCode.NOT_FOUND.require(existing != null, "Invoice not found: " + invoiceId);

            String previousStatus = (String) existing.get("status");
            UUID clientUuid = UUID.fromString((String) existing.get("clientUuid"));
            String currency = (String) existing.get("currency");
            BigDecimal originalAmount = (BigDecimal) existing.get("amount");
            BigDecimal refundAmount = payload != null && payload.amount() != null
                    ? requirePositiveAmount(payload.amount(), "amount")
                    : originalAmount;
            String reason = parseString(payload != null ? payload.reason() : null, "Aflyst session / Kreditnota");
            String authorName = extractAuthorName(auth);

            Map<String, Object> updatedInvoice = killBillClient.refundInvoice(invoiceId, refundAmount, reason, authorName);
            String creditGlAccount = "PAID".equals(previousStatus) ? "1100" : "1200";

            Map<String, Object> reversalGl = fineractClient.postJournalEntry(
                    "4100",
                    creditGlAccount,
                    refundAmount,
                    currency,
                    (String) updatedInvoice.get("creditNoteId"),
                    "Kreditnota / Refundering for " + invoiceId + ": " + reason
            );

            String originalCommitHash = invoiceCommitHashes.get(invoiceId);
            String markdown = "- **Kreditnota ID:** `" + updatedInvoice.get("creditNoteId") + "`\n"
                    + "- **Oprindelig Faktura:** `" + invoiceId + "`\n"
                    + "- **Refunderet Beløb:** " + refundAmount + " " + currency + "\n"
                    + "- **Fineract Modpostering:** `" + reversalGl.get("journalEntryId") + "` (Debet 4100 / Kredit " + creditGlAccount + ")";

            String commitHash = financeGitService.commitFinancialVoucher(
                    clientUuid,
                    "CREDIT_NOTE",
                    "Kreditnota for " + invoiceId + " (" + refundAmount + " " + currency + ")",
                    markdown,
                    authorName,
                    originalCommitHash
            );

            return toInvoiceItemDto(
                    updatedInvoice,
                    (BigDecimal) updatedInvoice.get("amount"),
                    null,
                    null,
                    (String) reversalGl.get("journalEntryId"),
                    originalCommitHash,
                    commitHash
            );
        }

        public PrepaidSavingsDto topUpPrepaidCard(PrepaidTopUpRequestDto payload, Authentication auth) {
            UUID clientUuid = parseUuid(payload != null ? payload.clientUuid() : null, "clientUuid");
            requireClientSelfOrTherapist(clientUuid, auth);

            BigDecimal amount = requirePositiveAmount(payload.amount(), "amount");
            int clips = payload.clips() != null ? payload.clips() : 5;
            String currency = parseString(payload.currency(), "DKK");
            String authorName = extractAuthorName(auth);

            Map<String, Object> invoice = killBillClient.createInvoiceAndCharge(
                    clientUuid,
                    "Klippekort optankning (" + clips + " klip)",
                    amount,
                    currency,
                    true,
                    null,
                    authorName
            );
            String invoiceId = (String) invoice.get("invoiceId");

            Map<String, Object> savings = fineractClient.depositToSavings(
                    clientUuid,
                    amount,
                    clips,
                    currency,
                    invoiceId
            );

            String markdown = "- **Fineract Klippekort Konto:** `" + savings.get("savingsAccountId") + "`\n"
                    + "- **Kill Bill Faktura:** `" + invoiceId + "`\n"
                    + "- **Tilføjede Klip:** " + clips + " (Ny saldo: " + savings.get("remainingClips") + " klip / " + savings.get("balance") + " " + currency + ")\n"
                    + "- **Fineract Bogføring:** `" + savings.get("journalEntryId") + "` (Debet 1100 / Kredit 2100)";

            String commitHash = financeGitService.commitFinancialVoucher(
                    clientUuid,
                    "PREPAID_TOPUP",
                    "Klippekort optankning +" + clips + " klip (" + amount + " " + currency + ")",
                    markdown,
                    authorName,
                    null
            );
            invoiceCommitHashes.put(invoiceId, commitHash);

            return toPrepaidSavingsDto(savings, invoiceId, commitHash);
        }

        public PrepaidSavingsDto consumePrepaidClip(PrepaidConsumeRequestDto payload, Authentication auth) {
            UUID clientUuid = parseUuid(payload != null ? payload.clientUuid() : null, "clientUuid");
            requireClientSelfOrTherapist(clientUuid, auth);
            int clipsToUse = payload.clips() != null ? payload.clips() : 1;
            String appointmentUuid = parseString(payload.appointmentUuid(), "SESSION");
            String clinicalCommitHash = parseString(payload.clinicalCommitHash(), appointmentUuid);
            String authorName = extractAuthorName(auth);

            Map<String, Object> savings;
            try {
                savings = fineractClient.withdrawFromSavings(clientUuid, clipsToUse, appointmentUuid);
            } catch (IllegalStateException e) {
                throw ErrorCode.BAD_REQUEST.toException(e.getMessage());
            }

            String markdown = "- **Fineract Klippekort Konto:** `" + savings.get("savingsAccountId") + "`\n"
                    + "- **Forbrugte Klip:** " + clipsToUse + " (Rest: " + savings.get("remainingClips") + " klip)\n"
                    + "- **Bogført Omsætning:** " + savings.get("deductedAmount") + " " + savings.get("currency") + "\n"
                    + "- **Fineract Bogføring:** `" + savings.get("journalEntryId") + "` (Debet 2100 / Kredit 4100)";

            String commitHash = financeGitService.commitFinancialVoucher(
                    clientUuid,
                    "PREPAID_CONSUME",
                    "Klippekort træk -" + clipsToUse + " klip for aftale " + appointmentUuid,
                    markdown,
                    authorName,
                    clinicalCommitHash
            );

            return toPrepaidSavingsDto(savings, null, commitHash);
        }

        public FinanceSubscriptionDto createSubscription(CreateSubscriptionRequestDto payload, Authentication auth) {
            UUID clientUuid = parseUuid(payload != null ? payload.clientUuid() : null, "clientUuid");
            requireClientSelfOrTherapist(clientUuid, auth);

            String planName = parseString(payload.planName(), "monthly-therapy-care");
            BigDecimal monthlyAmount = requirePositiveAmount(payload.monthlyAmount(), "monthlyAmount");
            String currency = parseString(payload.currency(), "DKK");
            String authorName = extractAuthorName(auth);

            Map<String, Object> subscription = killBillClient.createSubscription(
                    clientUuid,
                    planName,
                    monthlyAmount,
                    currency,
                    authorName
            );
            String initialInvoiceId = (String) subscription.get("initialInvoiceId");

            Map<String, Object> glEntry = fineractClient.postJournalEntry(
                    "1100",
                    "4200",
                    monthlyAmount,
                    currency,
                    initialInvoiceId,
                    "Abonnementsoprettelse (" + planName + ")"
            );

            String markdown = "- **Kill Bill Abonnement:** `" + subscription.get("subscriptionId") + "` (" + planName + ")\n"
                    + "- **Månedligt Beløb:** " + monthlyAmount + " " + currency + "\n"
                    + "- **Første Faktura:** `" + initialInvoiceId + "`\n"
                    + "- **Fineract Bogføring:** `" + glEntry.get("journalEntryId") + "` (Debet 1100 / Kredit 4200)";

            String commitHash = financeGitService.commitFinancialVoucher(
                    clientUuid,
                    "SUBSCRIPTION_CREATED",
                    "Abonnement oprettet: " + planName + " (" + monthlyAmount + " " + currency + "/md)",
                    markdown,
                    authorName,
                    null
            );
            invoiceCommitHashes.put(initialInvoiceId, commitHash);

            return toSubscriptionDto(subscription, (String) glEntry.get("journalEntryId"), commitHash);
        }

        public InstallmentPlanDto createInstallmentPlan(CreateInstallmentPlanRequestDto payload, Authentication auth) {
            requireTherapist(auth);
            UUID clientUuid = parseUuid(payload != null ? payload.clientUuid() : null, "clientUuid");
            String description = parseString(payload.description(), "Traumebehandlingsforløb");
            BigDecimal principalAmount = requirePositiveAmount(payload.principalAmount(), "principalAmount");
            int installmentsCount = payload.installmentsCount() != null ? payload.installmentsCount() : 4;
            String currency = parseString(payload.currency(), "DKK");
            String authorName = extractAuthorName(auth);

            Map<String, Object> loan = fineractClient.createInstallmentLoan(
                    clientUuid,
                    description,
                    principalAmount,
                    installmentsCount,
                    currency
            );

            String markdown = "- **Fineract Låne/Afdrags-ID:** `" + loan.get("loanId") + "`\n"
                    + "- **Hovedstol:** " + principalAmount + " " + currency + " over " + installmentsCount + " rater á " + loan.get("installmentAmount") + " " + currency + "\n"
                    + "- **Fineract Bogføring:** `" + loan.get("journalEntryId") + "` (Debet 1200 / Kredit 4100)";

            String commitHash = financeGitService.commitFinancialVoucher(
                    clientUuid,
                    "INSTALLMENT_PLAN_CREATED",
                    "Afdragsordning oprettet: " + description + " (" + principalAmount + " " + currency + ")",
                    markdown,
                    authorName,
                    null
            );

            return toInstallmentPlanDto(loan, null, commitHash);
        }

        public InstallmentPlanDto repayInstallment(String loanId, RepayInstallmentRequestDto payload, Authentication auth) {
            Map<String, Object> existingLoan = fineractClient.getLoan(loanId);
            ErrorCode.NOT_FOUND.require(existingLoan != null, "Installment plan not found: " + loanId);

            UUID clientUuid = UUID.fromString((String) existingLoan.get("clientUuid"));
            requireClientSelfOrTherapist(clientUuid, auth);

            BigDecimal customAmount = payload != null && payload.amount() != null
                    ? requirePositiveAmount(payload.amount(), "amount")
                    : null;
            BigDecimal effectiveAmount = customAmount != null
                    ? customAmount
                    : (BigDecimal) existingLoan.get("installmentAmount");
            String currency = (String) existingLoan.get("currency");
            String authorName = extractAuthorName(auth);

            Map<String, Object> invoice = killBillClient.createInvoiceAndCharge(
                    clientUuid,
                    "Afdrag på " + loanId,
                    effectiveAmount,
                    currency,
                    true,
                    null,
                    authorName
            );
            String invoiceId = (String) invoice.get("invoiceId");

            Map<String, Object> updatedLoan = fineractClient.repayInstallmentLoan(loanId, effectiveAmount, invoiceId);

            String markdown = "- **Fineract Låne/Afdrags-ID:** `" + loanId + "`\n"
                    + "- **Kill Bill Rate-Faktura:** `" + invoiceId + "`\n"
                    + "- **Betalt Afdrag:** " + updatedLoan.get("paidAmount") + " " + currency
                    + " (Restgæld: " + updatedLoan.get("remainingPrincipal") + " " + currency + ")\n"
                    + "- **Fineract Bogføring:** `" + updatedLoan.get("repaymentJournalEntryId") + "` (Debet 1100 / Kredit 1200)";

            String commitHash = financeGitService.commitFinancialVoucher(
                    clientUuid,
                    "INSTALLMENT_REPAYMENT",
                    "Afdrag betalt på " + loanId + " (" + updatedLoan.get("paidAmount") + " " + currency + ")",
                    markdown,
                    authorName,
                    null
            );
            invoiceCommitHashes.put(invoiceId, commitHash);

            return toInstallmentPlanDto(updatedLoan, invoiceId, commitHash);
        }

        public ClientFinanceOverviewDto getClientFinanceOverview(UUID clientUuid, Authentication auth) {
            requireClientSelfOrTherapist(clientUuid, auth);

            List<FinanceInvoiceItemDto> invoices = killBillClient.getClientInvoices(clientUuid).stream()
                    .map(inv -> toInvoiceItemDto(
                            inv,
                            (BigDecimal) inv.get("amount"),
                            null,
                            null,
                            null,
                            null,
                            invoiceCommitHashes.get((String) inv.get("invoiceId"))
                    ))
                    .toList();
            PrepaidSavingsDto savings = toPrepaidSavingsDto(
                    fineractClient.getOrCreateSavingsAccount(clientUuid, "DKK"), null, null
            );
            List<FinanceSubscriptionDto> subscriptions = killBillClient.getClientSubscriptions(clientUuid).stream()
                    .map(s -> toSubscriptionDto(s, null, null))
                    .toList();
            List<InstallmentPlanDto> loans = fineractClient.getClientLoans(clientUuid).stream()
                    .map(l -> toInstallmentPlanDto(l, null, null))
                    .toList();
            List<VippsAgreementItemDto> agreements = vippsPlugin.getClientAgreements(clientUuid).stream()
                    .map(FinanceService::toVippsAgreementItemDto)
                    .toList();
            VippsConfigDto vippsConfig = toVippsConfigDto(vippsPlugin.getPublicConfig(clientUuid));
            List<FinanceGitCommitDto> history = financeGitService.getClientFinanceHistory(clientUuid).stream()
                    .map(FinanceService::toGitCommitDto)
                    .toList();

            return new ClientFinanceOverviewDto(
                    clientUuid.toString(),
                    invoices,
                    savings,
                    subscriptions,
                    loans,
                    agreements,
                    vippsConfig,
                    history
            );
        }

        public GeneralLedgerSummaryDto getGeneralLedgerSummary(Authentication auth) {
            requireTherapist(auth);
            UUID callerUuid = extractUserUuid(auth);

            List<GlAccountDto> chart = fineractClient.getChartOfAccounts().stream()
                    .map(acc -> new GlAccountDto(
                            (String) acc.get("glCode"),
                            (String) acc.get("code"),
                            (String) acc.get("name"),
                            (String) acc.get("type"),
                            (BigDecimal) acc.get("totalDebits"),
                            (BigDecimal) acc.get("totalCredits"),
                            (BigDecimal) acc.get("balance")
                    ))
                    .toList();
            List<GlJournalEntryDto> entries = fineractClient.getJournalEntries().stream()
                    .map(e -> new GlJournalEntryDto(
                            (String) e.get("journalEntryId"),
                            (String) e.get("debitGlCode"),
                            (String) e.get("debitAccountName"),
                            (String) e.get("creditGlCode"),
                            (String) e.get("creditAccountName"),
                            (BigDecimal) e.get("amount"),
                            (String) e.get("currency"),
                            (String) e.get("referenceId"),
                            (String) e.get("comments"),
                            (String) e.get("createdAt")
                    ))
                    .toList();
            List<VippsAgreementItemDto> agreements = vippsPlugin.getClientAgreements(callerUuid).stream()
                    .map(FinanceService::toVippsAgreementItemDto)
                    .toList();
            VippsConfigDto vippsConfig = toVippsConfigDto(vippsPlugin.getPublicConfig(callerUuid));
            List<FinanceGitCommitDto> history = financeGitService.getGeneralLedgerHistory().stream()
                    .map(FinanceService::toGitCommitDto)
                    .toList();

            return new GeneralLedgerSummaryDto(chart, entries, agreements, vippsConfig, history);
        }

        public VippsConfigDto getVippsConfig(Authentication auth) {
            UUID callerUuid = extractUserUuid(auth);
            return toVippsConfigDto(vippsPlugin.getPublicConfig(callerUuid));
        }

        public VippsCheckoutReceiptDto processVippsCheckout(VippsCheckoutRequestDto payload, Authentication auth) {
            UUID callerUuid = extractUserUuid(auth);
            UUID clientUuid = payload != null && payload.clientUuid() != null
                    ? parseUuid(payload.clientUuid(), "clientUuid")
                    : callerUuid;
            requireClientSelfOrTherapist(clientUuid, auth);

            String rawProductType = parseString(payload != null ? payload.productType() : null, "SUBSCRIPTION");
            BigDecimal defaultAmount = "SESSION_INVOICE".equalsIgnoreCase(rawProductType)
                    ? PRICE_SINGLE_SESSION_DKK
                    : PRICE_SUBSCRIPTION_DKK;
            BigDecimal requestedAmount = payload != null && payload.amount() != null
                    ? requirePositiveAmount(payload.amount(), "amount")
                    : defaultAmount;
            String customPlanName = parseString(payload != null ? payload.planName() : null, "EduJournal Betaling");
            VippsMobilePayOsgiPlugin.CheckoutPlanSpec spec = vippsPlugin.resolveSpec(rawProductType, requestedAmount, customPlanName);

            String paymentMethod = parseString(payload != null ? payload.paymentMethod() : null, "MOBILEPAY").toUpperCase(Locale.ROOT);
            Map<String, Object> instrumentPayload = new LinkedHashMap<>();
            if (payload != null) {
                if (payload.phoneNumber() != null) instrumentPayload.put("phoneNumber", payload.phoneNumber());
                if (payload.cardToken() != null) instrumentPayload.put("cardToken", payload.cardToken());
                if (payload.cardLast4() != null) instrumentPayload.put("cardLast4", payload.cardLast4());
                if (payload.cardBrand() != null) instrumentPayload.put("cardBrand", payload.cardBrand());
            }
            String maskedInstrument = vippsPlugin.validateAndMaskInstrument(paymentMethod, instrumentPayload);
            String currency = parseString(payload != null ? payload.currency() : null, "DKK");
            String authorName = extractAuthorName(auth);

            String invoiceId;
            String subscriptionId = null;
            String journalEntryId;
            PrepaidSavingsDto prepaidSavingsDto = null;
            FinanceSubscriptionDto subscriptionDto = null;

            if ("CLIP_CARD".equals(spec.productType())) {
                int clips = payload != null && payload.clips() != null ? payload.clips() : 5;
                Map<String, Object> invoice = killBillClient.createInvoiceAndCharge(
                        clientUuid, "Vipps Klippekort (" + clips + " klip)", spec.amount(), currency, true, null, authorName
                );
                invoiceId = (String) invoice.get("invoiceId");
                Map<String, Object> savings = fineractClient.depositToSavings(clientUuid, spec.amount(), clips, currency, invoiceId);
                journalEntryId = (String) savings.get("journalEntryId");
                prepaidSavingsDto = toPrepaidSavingsDto(savings, invoiceId, null);
            } else if (spec.recurring()) {
                Map<String, Object> subscription = killBillClient.createSubscription(
                        clientUuid, spec.planName(), spec.amount(), currency, authorName
                );
                subscriptionId = (String) subscription.get("subscriptionId");
                invoiceId = (String) subscription.get("initialInvoiceId");
                Map<String, Object> glEntry = fineractClient.postJournalEntry(
                        GL_ACCOUNT_BANK, spec.glCreditAccount(), spec.amount(), currency, invoiceId,
                        "Vipps OSGi Abonnement (" + spec.planName() + ") -> " + spec.payoutIban()
                );
                journalEntryId = (String) glEntry.get("journalEntryId");
                subscriptionDto = toSubscriptionDto(subscription, journalEntryId, null);
            } else {
                Map<String, Object> invoice = killBillClient.createInvoiceAndCharge(
                        clientUuid, spec.planName(), spec.amount(), currency, true, null, authorName
                );
                invoiceId = (String) invoice.get("invoiceId");
                Map<String, Object> glEntry = fineractClient.postJournalEntry(
                        GL_ACCOUNT_BANK, spec.glCreditAccount(), spec.amount(), currency, invoiceId,
                        "Vipps OSGi Konsultation (" + spec.planName() + ")"
                );
                journalEntryId = (String) glEntry.get("journalEntryId");
            }

            Map<String, Object> gatewayResult = vippsPlugin.executeGatewayPayment(
                    clientUuid, spec, paymentMethod, maskedInstrument, currency, subscriptionId,
                    parseString(payload != null ? payload.phoneNumber() : null, null)
            );

            String markdown = "- **Kill Bill OSGi Plugin:** `" + gatewayResult.get("bundleSymbolicName") + "`\n"
                    + "- **Produkt / Adgang:** `" + spec.productType() + "` (" + spec.planName() + ")\n"
                    + "- **Betalingsinstrument:** " + maskedInstrument + "\n"
                    + "- **Payout Destination:** IBAN `" + spec.payoutIban() + "` | Vipps MSN `" + spec.vippsMsn() + "`\n"
                    + "- **Kill Bill Faktura:** `" + invoiceId + "` | Ref `" + gatewayResult.get("vippsReferenceId") + "`\n"
                    + "- **Fineract Bogføring:** `" + journalEntryId + "` (Debet 1100 / Kredit " + spec.glCreditAccount() + ")";

            String commitHash = financeGitService.commitFinancialVoucher(
                    clientUuid,
                    "VIPPS_OSGI_CHECKOUT",
                    spec.planName() + " (" + spec.amount() + " " + currency + ") -> " + spec.payoutIban(),
                    markdown,
                    authorName,
                    null
            );
            invoiceCommitHashes.put(invoiceId, commitHash);
            if (gatewayResult.get("agreementId") != null) {
                vippsPlugin.attachCommitHash((String) gatewayResult.get("agreementId"), commitHash);
            }

            return new VippsCheckoutReceiptDto(
                    (String) gatewayResult.get("pluginName"),
                    (String) gatewayResult.get("bundleSymbolicName"),
                    (String) gatewayResult.get("agreementId"),
                    (String) gatewayResult.get("vippsReferenceId"),
                    (String) gatewayResult.get("chargeId"),
                    (String) gatewayResult.get("redirectUrl"),
                    (String) gatewayResult.get("merchantName"),
                    (String) gatewayResult.get("merchantCvr"),
                    (String) gatewayResult.get("apiBaseUrl"),
                    (String) gatewayResult.get("payoutIban"),
                    (String) gatewayResult.get("vippsMsn"),
                    (String) gatewayResult.get("grantedRole"),
                    (String) gatewayResult.get("keycloakRealmRole"),
                    "PAID",
                    clientUuid.toString(),
                    spec.productType(),
                    spec.planName(),
                    spec.amount(),
                    currency,
                    paymentMethod,
                    maskedInstrument,
                    invoiceId,
                    subscriptionId,
                    journalEntryId,
                    spec.glCreditAccount(),
                    commitHash,
                    prepaidSavingsDto,
                    subscriptionDto
            );
        }

        public VippsAgreementItemDto chargeVippsAgreement(String agreementId, Authentication auth) {
            Map<String, Object> existing = vippsPlugin.getAgreement(agreementId);
            ErrorCode.NOT_FOUND.require(existing != null, "Vipps agreement not found: " + agreementId);
            UUID clientUuid = UUID.fromString((String) existing.get("clientUuid"));
            requireClientSelfOrTherapist(clientUuid, auth);

            Map<String, Object> updatedAgreement = vippsPlugin.chargeRecurringAgreement(agreementId);
            BigDecimal amount = (BigDecimal) updatedAgreement.get("amountDkk");
            String currency = (String) updatedAgreement.get("currency");
            String glCreditAccount = (String) updatedAgreement.get("glCreditAccount");
            String authorName = extractAuthorName(auth);

            Map<String, Object> invoice = killBillClient.createInvoiceAndCharge(
                    clientUuid,
                    "Vipps Recurring rate #" + updatedAgreement.get("chargeCount") + " (" + updatedAgreement.get("planName") + ")",
                    amount,
                    currency,
                    true,
                    null,
                    authorName
            );
            String invoiceId = (String) invoice.get("invoiceId");
            Map<String, Object> glEntry = fineractClient.postJournalEntry(
                    GL_ACCOUNT_BANK, glCreditAccount, amount, currency, invoiceId,
                    "Vipps Recurring trækning " + agreementId
            );

            String markdown = "- **Vipps Aftale:** `" + agreementId + "` | Charge `" + updatedAgreement.get("lastChargeId") + "`\n"
                    + "- **Payout Destination:** IBAN `" + updatedAgreement.get("payoutIban") + "` | MSN `" + updatedAgreement.get("vippsMsn") + "`\n"
                    + "- **Fineract Bogføring:** `" + glEntry.get("journalEntryId") + "` (Debet 1100 / Kredit " + glCreditAccount + ")";
            String commitHash = financeGitService.commitFinancialVoucher(
                    clientUuid, "VIPPS_RECURRING_CHARGE",
                    "Vipps rate #" + updatedAgreement.get("chargeCount") + " (" + amount + " " + currency + ")",
                    markdown, authorName, null
            );
            invoiceCommitHashes.put(invoiceId, commitHash);
            updatedAgreement.put("invoiceId", invoiceId);
            updatedAgreement.put("journalEntryId", glEntry.get("journalEntryId"));
            updatedAgreement.put("gitCommitHash", commitHash);
            return toVippsAgreementItemDto(updatedAgreement);
        }

        public VippsAgreementItemDto cancelVippsAgreement(String agreementId, Authentication auth) {
            Map<String, Object> existing = vippsPlugin.getAgreement(agreementId);
            ErrorCode.NOT_FOUND.require(existing != null, "Vipps agreement not found: " + agreementId);
            UUID clientUuid = UUID.fromString((String) existing.get("clientUuid"));
            requireClientSelfOrTherapist(clientUuid, auth);

            String authorName = extractAuthorName(auth);
            Map<String, Object> stopped = vippsPlugin.cancelAgreement(agreementId);
            killBillClient.cancelSubscription(clientUuid, (String) stopped.get("subscriptionId"), authorName);

            String commitHash = financeGitService.commitFinancialVoucher(
                    clientUuid,
                    "VIPPS_AGREEMENT_STOPPED",
                    "Vipps Recurring aftale opsagt: " + agreementId,
                    "- **Vipps Aftale:** `" + agreementId + "` (`STOPPED`)\n- **Kill Bill Abonnement:** `" + stopped.get("subscriptionId") + "` (`CANCELLED`)",
                    authorName,
                    null
            );
            stopped.put("gitCommitHash", commitHash);
            return toVippsAgreementItemDto(stopped);
        }

        public FinanceCommitSnapshotDto getCommitSnapshot(String commitHash, Authentication auth) {
            UUID callerUuid = extractUserUuid(auth);
            Map<String, Object> snapshot = financeGitService.getCommitSnapshot(commitHash);
            ErrorCode.NOT_FOUND.require(snapshot != null, "Finance commit not found: " + commitHash);

            if (!isTherapist(auth)) {
                String glSnapshot = String.valueOf(snapshot.get("generalLedgerSnapshot"));
                ErrorCode.FORBIDDEN.require(
                        glSnapshot.contains(callerUuid.toString()),
                        "Client is not permitted to inspect another client's voucher commit"
                );
            }
            return new FinanceCommitSnapshotDto(
                    (String) snapshot.get("commitHash"),
                    (String) snapshot.get("fullHash"),
                    (String) snapshot.get("message"),
                    (String) snapshot.get("author"),
                    (String) snapshot.get("timestamp"),
                    (String) snapshot.get("generalLedgerSnapshot")
            );
        }

        public List<FinanceInvoiceItemDto> listInvoicesForCaller(Authentication auth) {
            UUID callerUuid = extractUserUuid(auth);
            List<Map<String, Object>> rawInvoices = isTherapist(auth)
                    ? killBillClient.getAllInvoices()
                    : killBillClient.getClientInvoices(callerUuid);
            List<FinanceInvoiceItemDto> result = new ArrayList<>(rawInvoices.size());
            for (Map<String, Object> inv : rawInvoices) {
                String invoiceId = (String) inv.get("invoiceId");
                result.add(toInvoiceItemDto(
                        inv,
                        (BigDecimal) inv.get("amount"),
                        null,
                        null,
                        null,
                        null,
                        invoiceCommitHashes.get(invoiceId)
                ));
            }
            return result;
        }

        private static FinanceInvoiceItemDto toInvoiceItemDto(
                Map<String, Object> inv,
                BigDecimal amountGrossDkk,
                String journalEntryId,
                String settlementJournalEntryId,
                String reversalJournalEntryId,
                String referencedInvoiceCommitHash,
                String gitCommitHash
        ) {
            String invoiceId = (String) inv.get("invoiceId");
            return new FinanceInvoiceItemDto(
                    invoiceId,
                    invoiceId,
                    invoiceId,
                    (String) inv.get("accountId"),
                    (String) inv.get("clientUuid"),
                    (String) inv.get("description"),
                    (BigDecimal) inv.get("amount"),
                    amountGrossDkk,
                    (BigDecimal) inv.get("refundedAmount"),
                    (String) inv.get("currency"),
                    (String) inv.get("status"),
                    (String) inv.get("paymentId"),
                    (String) inv.get("appointmentUuid"),
                    (String) inv.get("createdAt"),
                    (String) inv.get("creditNoteId"),
                    (String) inv.get("refundReason"),
                    journalEntryId,
                    settlementJournalEntryId,
                    reversalJournalEntryId,
                    referencedInvoiceCommitHash,
                    gitCommitHash
            );
        }

        private static PrepaidSavingsDto toPrepaidSavingsDto(
                Map<String, Object> savings,
                String invoiceId,
                String gitCommitHash
        ) {
            return new PrepaidSavingsDto(
                    (String) savings.get("savingsAccountId"),
                    (String) savings.get("clientUuid"),
                    (BigDecimal) savings.get("balance"),
                    ((Number) savings.get("remainingClips")).intValue(),
                    (BigDecimal) savings.get("clipUnitPrice"),
                    (String) savings.get("currency"),
                    (String) savings.get("updatedAt"),
                    (String) savings.get("journalEntryId"),
                    (BigDecimal) savings.get("deductedAmount"),
                    invoiceId,
                    gitCommitHash
            );
        }

        private static FinanceSubscriptionDto toSubscriptionDto(
                Map<String, Object> sub,
                String journalEntryId,
                String gitCommitHash
        ) {
            return new FinanceSubscriptionDto(
                    (String) sub.get("subscriptionId"),
                    (String) sub.get("accountId"),
                    (String) sub.get("clientUuid"),
                    (String) sub.get("planName"),
                    (BigDecimal) sub.get("monthlyAmount"),
                    (String) sub.get("currency"),
                    (String) sub.get("status"),
                    (String) sub.get("initialInvoiceId"),
                    (String) sub.get("createdAt"),
                    journalEntryId,
                    gitCommitHash
            );
        }

        private static InstallmentPlanDto toInstallmentPlanDto(
                Map<String, Object> loan,
                String invoiceId,
                String gitCommitHash
        ) {
            return new InstallmentPlanDto(
                    (String) loan.get("loanId"),
                    (String) loan.get("clientUuid"),
                    (String) loan.get("description"),
                    (BigDecimal) loan.get("principalAmount"),
                    (BigDecimal) loan.get("remainingPrincipal"),
                    ((Number) loan.get("installmentsCount")).intValue(),
                    ((Number) loan.get("paidInstallments")).intValue(),
                    (BigDecimal) loan.get("installmentAmount"),
                    (String) loan.get("currency"),
                    (String) loan.get("status"),
                    (String) loan.get("journalEntryId"),
                    (String) loan.get("createdAt"),
                    (BigDecimal) loan.get("paidAmount"),
                    (String) loan.get("repaymentJournalEntryId"),
                    invoiceId,
                    gitCommitHash
            );
        }

        private static FinanceGitCommitDto toGitCommitDto(Map<String, Object> item) {
            return new FinanceGitCommitDto(
                    (String) item.get("commitHash"),
                    (String) item.get("fullHash"),
                    (String) item.get("message"),
                    (String) item.get("author"),
                    (String) item.get("timestamp"),
                    (String) item.get("snapshot")
            );
        }

        private static VippsTierConfigDto toVippsTierConfigDto(Map<String, Object> tier) {
            return new VippsTierConfigDto(
                    (String) tier.get("productType"),
                    (String) tier.get("planName"),
                    (BigDecimal) tier.get("amountDkk"),
                    (String) tier.get("payoutIban"),
                    (String) tier.get("vippsMsn"),
                    (String) tier.get("glAccount"),
                    (String) tier.get("grantedRole")
            );
        }

        private static VippsAgreementItemDto toVippsAgreementItemDto(Map<String, Object> agr) {
            return new VippsAgreementItemDto(
                    (String) agr.get("agreementId"),
                    (String) agr.get("subscriptionId"),
                    (String) agr.get("clientUuid"),
                    (String) agr.get("productType"),
                    (String) agr.get("planName"),
                    (BigDecimal) agr.get("amountDkk"),
                    (String) agr.get("currency"),
                    (String) agr.get("paymentMethod"),
                    (String) agr.get("maskedInstrument"),
                    (String) agr.get("payoutIban"),
                    (String) agr.get("vippsMsn"),
                    (String) agr.get("glCreditAccount"),
                    (String) agr.get("grantedRole"),
                    (String) agr.get("keycloakRealmRole"),
                    (String) agr.get("status"),
                    agr.get("chargeCount") != null ? ((Number) agr.get("chargeCount")).intValue() : null,
                    (String) agr.get("lastChargeId"),
                    (String) agr.get("createdAt"),
                    (String) agr.get("gitCommitHash"),
                    (String) agr.get("invoiceId"),
                    (String) agr.get("journalEntryId")
            );
        }

        @SuppressWarnings("unchecked")
        private static VippsConfigDto toVippsConfigDto(Map<String, Object> cfg) {
            Map<String, Object> tiersMap = (Map<String, Object>) cfg.get("tiers");
            VippsTiersDto tiers = new VippsTiersDto(
                    toVippsTierConfigDto((Map<String, Object>) tiersMap.get("THERAPIST_ACCESS")),
                    toVippsTierConfigDto((Map<String, Object>) tiersMap.get("MANAGEMENT_ACCESS"))
            );
            List<Map<String, Object>> rawAgreements = (List<Map<String, Object>>) cfg.get("agreements");
            List<VippsAgreementItemDto> agreements = rawAgreements.stream()
                    .map(FinanceService::toVippsAgreementItemDto)
                    .toList();
            return new VippsConfigDto(
                    (String) cfg.get("bundleSymbolicName"),
                    (String) cfg.get("bundleVersion"),
                    (String) cfg.get("pluginName"),
                    (String) cfg.get("apiBaseUrl"),
                    (String) cfg.get("merchantName"),
                    (String) cfg.get("merchantCvr"),
                    Boolean.TRUE.equals(cfg.get("remoteEnabled")),
                    (String) cfg.get("clinicPayoutIban"),
                    (String) cfg.get("clinicVippsMsn"),
                    (BigDecimal) cfg.get("singleSessionAmountDkk"),
                    (BigDecimal) cfg.get("subscriptionAmountDkk"),
                    (BigDecimal) cfg.get("clipCardAmountDkk"),
                    tiers,
                    (List<String>) cfg.get("grantedRoles"),
                    agreements
            );
        }

        private void requireTherapist(Authentication auth) {
            extractUserUuid(auth);
            ErrorCode.FORBIDDEN.require(
                    isTherapist(auth),
                    "Therapist role is required for this financial operation"
            );
        }

        private void requireClientSelfOrTherapist(UUID targetClientUuid, Authentication auth) {
            UUID callerUuid = extractUserUuid(auth);
            ErrorCode.FORBIDDEN.require(
                    isTherapist(auth) || callerUuid.equals(targetClientUuid),
                    "Access denied to another client's financial records"
            );
        }

        private boolean isTherapist(Authentication auth) {
            for (GrantedAuthority authority : auth.getAuthorities()) {
                String role = authority.getAuthority();
                if ("ROLE_therapist".equalsIgnoreCase(role) || "ROLE_admin".equalsIgnoreCase(role)) {
                    return true;
                }
            }
            return vippsPlugin.hasPlatformAccess(extractUserUuid(auth));
        }

        private UUID extractUserUuid(Authentication auth) {
            if (auth == null || !(auth.getPrincipal() instanceof Jwt jwt) || jwt.getSubject() == null) {
                throw ErrorCode.UNAUTHORIZED.toException("Valid authenticated Keycloak JWT is required");
            }
            try {
                return UUID.fromString(jwt.getSubject());
            } catch (IllegalArgumentException e) {
                throw ErrorCode.UNAUTHORIZED.toException("Subject is not a valid UUID");
            }
        }

        private String extractAuthorName(Authentication auth) {
            Jwt jwt = (Jwt) auth.getPrincipal();
            String name = jwt.getClaimAsString("name");
            return (name != null && !name.isBlank()) ? name : "Klinik Økonomi";
        }

        private UUID parseUuid(Object raw, String fieldName) {
            ErrorCode.BAD_REQUEST.require(
                    raw != null && !String.valueOf(raw).isBlank(),
                    "Missing required UUID field: " + fieldName
            );
            try {
                return UUID.fromString(String.valueOf(raw).trim());
            } catch (IllegalArgumentException e) {
                throw ErrorCode.BAD_REQUEST.toException("Invalid UUID for field: " + fieldName);
            }
        }

        private BigDecimal requirePositiveAmount(BigDecimal value, String fieldName) {
            ErrorCode.BAD_REQUEST.require(value != null, "Missing amount field: " + fieldName);
            ErrorCode.BAD_REQUEST.require(
                    value.compareTo(BigDecimal.ZERO) > 0,
                    "Amount must be positive: " + fieldName
            );
            return value;
        }

        private String parseString(String raw, String fallback) {
            if (raw == null) {
                return fallback;
            }
            String text = raw.trim();
            return text.isEmpty() ? fallback : text;
        }
    }

    // =========================================================================
    // 5. REST CONTROLLERS (Package-Private)
    // =========================================================================

    @RestController
    @RequestMapping("/api/v1/finance")
    @CrossOrigin(origins = "*")
    static class FinanceController {

        private final FinanceService financeService;

        FinanceController(FinanceService financeService) {
            this.financeService = financeService;
        }

        @GetMapping
        public ResponseEntity<List<FinanceInvoiceItemDto>> listInvoices(Authentication auth) {
            return ResponseEntity.ok(financeService.listInvoicesForCaller(auth));
        }

        @PostMapping
        public ResponseEntity<FinanceInvoiceItemDto> createInvoice(
                @RequestBody SessionBillingRequestDto payload,
                Authentication auth
        ) {
            return billSingleSession(payload, auth);
        }

        @GetMapping("/client/{clientUuid}/overview")
        public ResponseEntity<ClientFinanceOverviewDto> getClientFinanceOverview(
                @PathVariable UUID clientUuid,
                Authentication auth
        ) {
            return ResponseEntity.ok(financeService.getClientFinanceOverview(clientUuid, auth));
        }

        @PostMapping("/invoices/session")
        public ResponseEntity<FinanceInvoiceItemDto> billSingleSession(
                @RequestBody SessionBillingRequestDto payload,
                Authentication auth
        ) {
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(financeService.billSingleSession(payload, auth));
        }

        @PostMapping("/invoices/{invoiceId}/refund")
        public ResponseEntity<FinanceInvoiceItemDto> refundInvoice(
                @PathVariable String invoiceId,
                @RequestBody(required = false) RefundInvoiceRequestDto payload,
                Authentication auth
        ) {
            return ResponseEntity.ok(financeService.refundInvoice(invoiceId, payload, auth));
        }

        @PostMapping("/prepaid/topup")
        public ResponseEntity<PrepaidSavingsDto> topUpPrepaidCard(
                @RequestBody PrepaidTopUpRequestDto payload,
                Authentication auth
        ) {
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(financeService.topUpPrepaidCard(payload, auth));
        }

        @PostMapping("/prepaid/consume")
        public ResponseEntity<PrepaidSavingsDto> consumePrepaidClip(
                @RequestBody PrepaidConsumeRequestDto payload,
                Authentication auth
        ) {
            return ResponseEntity.ok(financeService.consumePrepaidClip(payload, auth));
        }

        @PostMapping("/subscriptions")
        public ResponseEntity<FinanceSubscriptionDto> createSubscription(
                @RequestBody CreateSubscriptionRequestDto payload,
                Authentication auth
        ) {
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(financeService.createSubscription(payload, auth));
        }

        @PostMapping("/installment-plans")
        public ResponseEntity<InstallmentPlanDto> createInstallmentPlan(
                @RequestBody CreateInstallmentPlanRequestDto payload,
                Authentication auth
        ) {
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(financeService.createInstallmentPlan(payload, auth));
        }

        @PostMapping("/installment-plans/{planId}/repay")
        public ResponseEntity<InstallmentPlanDto> repayInstallment(
                @PathVariable String planId,
                @RequestBody(required = false) RepayInstallmentRequestDto payload,
                Authentication auth
        ) {
            return ResponseEntity.ok(financeService.repayInstallment(planId, payload, auth));
        }

        @GetMapping("/ledger/summary")
        public ResponseEntity<GeneralLedgerSummaryDto> getGeneralLedgerSummary(Authentication auth) {
            return ResponseEntity.ok(financeService.getGeneralLedgerSummary(auth));
        }

        @GetMapping("/ledger/commits/{commitHash}")
        public ResponseEntity<FinanceCommitSnapshotDto> getCommitSnapshot(
                @PathVariable String commitHash,
                Authentication auth
        ) {
            return ResponseEntity.ok(financeService.getCommitSnapshot(commitHash, auth));
        }

        @GetMapping("/vipps/config")
        public ResponseEntity<VippsConfigDto> getVippsConfig(Authentication auth) {
            return ResponseEntity.ok(financeService.getVippsConfig(auth));
        }

        @PostMapping("/vipps/checkout")
        public ResponseEntity<VippsCheckoutReceiptDto> vippsCheckout(
                @RequestBody VippsCheckoutRequestDto payload,
                Authentication auth
        ) {
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(financeService.processVippsCheckout(payload, auth));
        }

        @PostMapping("/vipps/agreements/{agreementId}/charge")
        public ResponseEntity<VippsAgreementItemDto> chargeVippsAgreement(
                @PathVariable String agreementId,
                Authentication auth
        ) {
            return ResponseEntity.ok(financeService.chargeVippsAgreement(agreementId, auth));
        }

        @PostMapping("/vipps/agreements/{agreementId}/cancel")
        public ResponseEntity<VippsAgreementItemDto> cancelVippsAgreement(
                @PathVariable String agreementId,
                Authentication auth
        ) {
            return ResponseEntity.ok(financeService.cancelVippsAgreement(agreementId, auth));
        }
    }
}
