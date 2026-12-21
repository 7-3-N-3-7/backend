package com.platform.features.finance;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.platform.core.BaseDomainCore.DomainException;
import com.platform.features.finance.FinanceFeature.*;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.OutputStream;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class FinanceServiceTest {

    @TempDir
    Path tempDir;

    private FinanceGitService financeGitService;
    private KillBillClient killBillClient;
    private FineractClient fineractClient;
    private VippsMobilePayOsgiPlugin vippsPlugin;
    private FinanceService financeService;
    private FinanceController financeController;
    private HttpServer mockServer;
    private final AtomicInteger mockStatusCode = new AtomicInteger(200);

    private final UUID clientA = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
    private final UUID clientB = UUID.fromString("99999999-8888-7777-6666-555555555555");
    private final UUID therapistUuid = UUID.fromString("11111111-2222-3333-4444-555555555555");

    @BeforeEach
    void setUp() throws Exception {
        financeGitService = new FinanceGitService();
        ReflectionTestUtils.setField(financeGitService, "repoPath", tempDir.resolve("finance-git").toString());
        financeGitService.init();

        killBillClient = new KillBillClient();
        ReflectionTestUtils.setField(killBillClient, "apiKey", "test-key");
        ReflectionTestUtils.setField(killBillClient, "apiSecret", "test-secret");
        ReflectionTestUtils.setField(killBillClient, "username", "admin");
        ReflectionTestUtils.setField(killBillClient, "password", "password");
        killBillClient.setRemoteConfiguration("http://127.0.0.1:18090", false);

        fineractClient = new FineractClient();
        ReflectionTestUtils.setField(fineractClient, "tenantId", "default");
        ReflectionTestUtils.setField(fineractClient, "username", "mifos");
        ReflectionTestUtils.setField(fineractClient, "password", "password");
        fineractClient.setRemoteConfiguration("http://127.0.0.1:18090/fineract-provider/api/v1", false);
        fineractClient.initChartOfAccounts();

        vippsPlugin = new VippsMobilePayOsgiPlugin();
        vippsPlugin.setRemoteConfiguration("http://127.0.0.1:18090", false);

        financeService = new FinanceService(killBillClient, fineractClient, financeGitService, vippsPlugin);
        financeController = new FinanceController(financeService);

        mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockServer.createContext("/", exchange -> {
            byte[] resp = "{\"status\":\"OK\"}".getBytes();
            exchange.sendResponseHeaders(mockStatusCode.get(), resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        mockServer.start();
    }

    @AfterEach
    void tearDown() {
        if (mockServer != null) {
            mockServer.stop(0);
        }
        financeGitService.close();
        ReflectionTestUtils.setField(financeGitService, "git", null);
        financeGitService.close();
    }

    private Authentication createJwtAuth(UUID userUuid, String fullName, String role) {
        Map<String, Object> claims = new LinkedHashMap<>();
        if (userUuid != null) {
            claims.put("sub", userUuid.toString());
        }
        if (fullName != null) {
            claims.put("name", fullName);
        } else {
            claims.put("preferred_username", "fallback-user");
        }
        Jwt jwt = new Jwt(
                "token-val",
                Instant.now().minusSeconds(10),
                Instant.now().plusSeconds(3600),
                Map.of("alg", "none"),
                claims
        );
        return new UsernamePasswordAuthenticationToken(
                jwt,
                "token-val",
                List.of(new SimpleGrantedAuthority("ROLE_" + role))
        );
    }

    @Test
    void testEndToEndControllerFlowsAndRemoteHttpAdapters() throws Exception {
        int port = mockServer.getAddress().getPort();
        String baseUrl = "http://127.0.0.1:" + port;
        killBillClient.setRemoteConfiguration(baseUrl, true);
        fineractClient.setRemoteConfiguration(baseUrl + "/fineract-provider/api/v1", true);

        Authentication therapistAuth = createJwtAuth(therapistUuid, "Dr. Maja Lind", "therapist");
        Authentication adminAuth = createJwtAuth(therapistUuid, "   ", "admin");
        Authentication clientAAuth = createJwtAuth(clientA, null, "client");
        Authentication clientBAuth = createJwtAuth(clientB, "Client B", "client");

        // 1. Bill unpaid session (payImmediately = false) and refund unpaid invoice (credits 1200)
        SessionBillingRequestDto unpaidPayload = new SessionBillingRequestDto(
                clientA.toString(), new BigDecimal("2.00"), null, null, "   ", null, null, false
        );
        ResponseEntity<FinanceInvoiceItemDto> unpaidResp = financeController.billSingleSession(unpaidPayload, adminAuth);
        assertEquals(HttpStatus.CREATED, unpaidResp.getStatusCode());
        String unpaidInvoiceId = unpaidResp.getBody().invoiceId();
        assertEquals("COMMITTED", unpaidResp.getBody().status());
        assertNull(unpaidResp.getBody().settlementJournalEntryId());

        // Second session for same client reuses existing Kill Bill account
        SessionBillingRequestDto paidPayload = new SessionBillingRequestDto(
                clientA.toString(), new BigDecimal("2.00"), null, null, null, null, "   ", true
        );
        ResponseEntity<FinanceInvoiceItemDto> paidResp = financeController.billSingleSession(paidPayload, clientAAuth);

        // Also test default payImmediately (when key is omitted)
        SessionBillingRequestDto defaultPayPayload = new SessionBillingRequestDto(
                clientA.toString(), new BigDecimal("2.00"), null, null, null, null, null, null
        );
        financeController.billSingleSession(defaultPayPayload, clientAAuth);
        assertEquals(HttpStatus.CREATED, paidResp.getStatusCode());
        String paidInvoiceId = paidResp.getBody().invoiceId();
        String commitHash = paidResp.getBody().gitCommitHash();
        assertNotNull(paidResp.getBody().settlementJournalEntryId());

        // Refund unpaid invoice with custom amount
        ResponseEntity<FinanceInvoiceItemDto> refundUnpaidResp = financeController.refundInvoice(
                unpaidInvoiceId,
                new RefundInvoiceRequestDto(new BigDecimal("2.00"), "Kreditnota ubetalt"),
                therapistAuth
        );
        assertEquals(HttpStatus.OK, refundUnpaidResp.getStatusCode());
        assertEquals("REFUNDED", refundUnpaidResp.getBody().status());

        // Refund paid invoice with default full amount (null request and empty request)
        ResponseEntity<FinanceInvoiceItemDto> refundPaidResp = financeController.refundInvoice(
                paidInvoiceId,
                null,
                therapistAuth
        );
        assertEquals(HttpStatus.OK, refundPaidResp.getStatusCode());

        // 2. Prepaid Klippekort top-up & full clip consumption
        ResponseEntity<PrepaidSavingsDto> topupResp = financeController.topUpPrepaidCard(
                new PrepaidTopUpRequestDto(clientA.toString(), new BigDecimal("3.00"), 2, null),
                clientAAuth
        );
        assertEquals(HttpStatus.CREATED, topupResp.getStatusCode());

        // Exercise default clips = 5 when clips is null
        ResponseEntity<PrepaidSavingsDto> defaultClipsTopup = financeController.topUpPrepaidCard(
                new PrepaidTopUpRequestDto(clientA.toString(), new BigDecimal("5.00"), null, null),
                clientAAuth
        );
        assertEquals(HttpStatus.CREATED, defaultClipsTopup.getStatusCode());

        // Consume 1 clip (with explicit clips=1, then default clips=null -> 1 clip)
        ResponseEntity<PrepaidSavingsDto> consume1 = financeController.consumePrepaidClip(
                new PrepaidConsumeRequestDto(clientA.toString(), 1, "apt-1", null),
                therapistAuth
        );
        assertEquals(HttpStatus.OK, consume1.getStatusCode());
        assertEquals(6, consume1.getBody().remainingClips());

        ResponseEntity<PrepaidSavingsDto> consumeDefault = financeController.consumePrepaidClip(
                new PrepaidConsumeRequestDto(clientA.toString(), null, "apt-default", null),
                therapistAuth
        );
        assertEquals(HttpStatus.OK, consumeDefault.getStatusCode());
        assertEquals(5, consumeDefault.getBody().remainingClips());

        ResponseEntity<PrepaidSavingsDto> consume2 = financeController.consumePrepaidClip(
                new PrepaidConsumeRequestDto(clientA.toString(), 5, "apt-2", null),
                therapistAuth
        );
        assertEquals(HttpStatus.OK, consume2.getStatusCode());
        assertEquals(0, consume2.getBody().remainingClips());

        // Consuming when 0 clips left throws 400 BAD_REQUEST
        DomainException clipEx = assertThrows(DomainException.class, () ->
                financeController.consumePrepaidClip(
                        new PrepaidConsumeRequestDto(clientA.toString(), 1, null, null),
                        therapistAuth
                )
        );
        assertEquals(400, clipEx.getStatus());

        // 3. Subscription & Installment Plan (repay custom amount + final installment closing loan)
        ResponseEntity<FinanceSubscriptionDto> subResp = financeController.createSubscription(
                new CreateSubscriptionRequestDto(clientA.toString(), "monthly-care", new BigDecimal("3.00"), null),
                clientAAuth
        );
        assertEquals(HttpStatus.CREATED, subResp.getStatusCode());

        ResponseEntity<InstallmentPlanDto> loanResp = financeController.createInstallmentPlan(
                new CreateInstallmentPlanRequestDto(clientA.toString(), null, new BigDecimal("6.00"), 2, null),
                therapistAuth
        );
        assertEquals(HttpStatus.CREATED, loanResp.getStatusCode());
        String loanId = loanResp.getBody().loanId();

        // Also cover default installmentsCount = 4 when omitted + non-null payload with null amount
        ResponseEntity<InstallmentPlanDto> defaultLoanResp = financeController.createInstallmentPlan(
                new CreateInstallmentPlanRequestDto(clientA.toString(), "4-rater", new BigDecimal("8.00"), null, null),
                therapistAuth
        );
        assertEquals(HttpStatus.CREATED, defaultLoanResp.getStatusCode());
        assertEquals(4, defaultLoanResp.getBody().installmentsCount());
        assertEquals(HttpStatus.OK, financeController.repayInstallment(
                defaultLoanResp.getBody().loanId(), new RepayInstallmentRequestDto(null), clientAAuth
        ).getStatusCode());

        // First repayment with null payload (default installment amount 3.00)
        ResponseEntity<InstallmentPlanDto> repay1 = financeController.repayInstallment(
                loanId,
                null,
                clientAAuth
        );
        assertEquals(HttpStatus.OK, repay1.getStatusCode());
        assertEquals("ACTIVE", repay1.getBody().status());

        // Second repayment with explicit amount (3.00) closes loan
        ResponseEntity<InstallmentPlanDto> repay2 = financeController.repayInstallment(
                loanId,
                new RepayInstallmentRequestDto(new BigDecimal("3.00")),
                therapistAuth
        );
        assertEquals(HttpStatus.OK, repay2.getStatusCode());
        assertEquals("CLOSED_OBLIGATIONS_MET", repay2.getBody().status());

        // 4. Overview, GL Summary, and Commit Snapshot RBAC
        ResponseEntity<ClientFinanceOverviewDto> overviewResp = financeController.getClientFinanceOverview(clientA, clientAAuth);
        assertEquals(HttpStatus.OK, overviewResp.getStatusCode());

        ResponseEntity<GeneralLedgerSummaryDto> glSummaryResp = financeController.getGeneralLedgerSummary(therapistAuth);
        assertEquals(HttpStatus.OK, glSummaryResp.getStatusCode());

        ResponseEntity<FinanceCommitSnapshotDto> snapByTherapist = financeController.getCommitSnapshot(commitHash, therapistAuth);
        assertEquals(HttpStatus.OK, snapByTherapist.getStatusCode());

        ResponseEntity<FinanceCommitSnapshotDto> snapByOwnerClient = financeController.getCommitSnapshot(commitHash, clientAAuth);
        assertEquals(HttpStatus.OK, snapByOwnerClient.getStatusCode());

        DomainException snapForbidden = assertThrows(DomainException.class, () ->
                financeController.getCommitSnapshot(commitHash, clientBAuth)
        );
        assertEquals(403, snapForbidden.getStatus());

        // Verify Jackson serialization of full overview, GL summary, and commit snapshot covers all DTO accessors
        ObjectMapper mapper = new JsonMapper();
        assertTrue(mapper.writeValueAsString(overviewResp.getBody()).contains(clientA.toString()));
        assertTrue(mapper.writeValueAsString(glSummaryResp.getBody()).contains("chartOfAccounts"));
        assertTrue(mapper.writeValueAsString(snapByTherapist.getBody()).contains(commitHash));
        assertTrue(mapper.writeValueAsString(refundUnpaidResp.getBody()).contains("REFUNDED"));
        assertTrue(mapper.writeValueAsString(refundPaidResp.getBody()).contains("REFUNDED"));
        assertTrue(mapper.writeValueAsString(topupResp.getBody()).contains(clientA.toString()));
        assertTrue(mapper.writeValueAsString(consume1.getBody()).contains(clientA.toString()));
        assertTrue(mapper.writeValueAsString(subResp.getBody()).contains("monthly-care"));
        assertTrue(mapper.writeValueAsString(repay2.getBody()).contains("CLOSED_OBLIGATIONS_MET"));
    }

    @Test
    void testValidationErrorsAndEdgeCases() throws Exception {
        Authentication therapistAuth = createJwtAuth(therapistUuid, "Dr. Maja Lind", "therapist");
        Authentication clientAAuth = createJwtAuth(clientA, "Client A", "client");

        // Empty history when client has no commits yet
        financeService.resetAll();
        killBillClient.ensureAccount(clientA, "DKK", "local-test");
        Map<String, Object> localInv = killBillClient.createInvoiceAndCharge(
                clientA, "Local", BigDecimal.TEN, "DKK", false, null, "local-test"
        );
        killBillClient.refundInvoice((String) localInv.get("invoiceId"), null, "null-amount-refund", "local-test");
        Map<String, Object> localLoan = fineractClient.createInstallmentLoan(
                clientA, "Local Loan", BigDecimal.valueOf(200), 2, "DKK"
        );
        fineractClient.repayInstallmentLoan((String) localLoan.get("loanId"), null, "INV-LOCAL");
        financeService.resetAll();

        assertTrue(financeGitService.getClientFinanceHistory(UUID.randomUUID()).isEmpty());
        assertTrue(killBillClient.getClientInvoices(UUID.randomUUID()).isEmpty());
        assertTrue(killBillClient.getClientSubscriptions(UUID.randomUUID()).isEmpty());
        assertNull(killBillClient.getInvoice("NON-EXISTENT"));
        assertNull(fineractClient.getLoan("NON-EXISTENT"));
        assertTrue(fineractClient.getClientLoans(UUID.randomUUID()).isEmpty());

        // Re-initializing FinanceGitService when .git already exists
        financeGitService.init();

        // Snapshot lookup for unknown or invalid ref
        assertNull(financeGitService.getCommitSnapshot("deadbeef"));
        assertNull(financeGitService.getCommitSnapshot("invalid..ref..syntax"));

        // TreeWalk path not found in commit returns empty string + blank referenceHash branch
        financeGitService.commitFinancialVoucher(
                clientA, "TEST_BLANK_REF", "Summary", "- test", "Author", "   "
        );
        String hash = financeGitService.commitFinancialVoucher(
                clientA, "TEST", "Summary", "- test", "Author", "ref123"
        );
        Method readBlob = FinanceGitService.class.getDeclaredMethod(
                "readBlobAtCommit",
                org.eclipse.jgit.lib.Repository.class,
                org.eclipse.jgit.revwalk.RevCommit.class,
                String.class
        );
        readBlob.setAccessible(true);
        org.eclipse.jgit.lib.Repository repo = ((org.eclipse.jgit.api.Git) ReflectionTestUtils.getField(financeGitService, "git")).getRepository();
        org.eclipse.jgit.revwalk.RevCommit revCommit = repo.parseCommit(repo.resolve(hash));
        assertEquals("", readBlob.invoke(financeGitService, repo, revCommit, "nonexistent/path.md"));

        // Direct client exceptions
        assertThrows(IllegalArgumentException.class, () ->
                killBillClient.refundInvoice("MISSING", BigDecimal.TEN, "reason", "tester")
        );
        assertThrows(IllegalArgumentException.class, () ->
                fineractClient.postJournalEntry("9999", "4100", BigDecimal.TEN, "DKK", "ref", "msg")
        );
        assertThrows(IllegalArgumentException.class, () ->
                fineractClient.postJournalEntry("1100", "9999", BigDecimal.TEN, "DKK", "ref", "msg")
        );
        assertThrows(IllegalArgumentException.class, () ->
                fineractClient.repayInstallmentLoan("MISSING-LOAN", BigDecimal.TEN, "INV-1")
        );

        // Deposit 0 clips with 0 balance edge case & withdrawal with >0 clips but 0 balance
        fineractClient.depositToSavings(clientB, BigDecimal.ZERO, 0, "DKK", "INV-0");
        Map<String, Object> savB = fineractClient.getOrCreateSavingsAccount(clientB, "DKK");
        savB.put("remainingClips", 2);
        savB.put("balance", BigDecimal.ZERO);
        assertThrows(IllegalStateException.class, () ->
                fineractClient.withdrawFromSavings(clientB, 1, "apt-zero")
        );

        // FinanceService validation errors (400 / 401 / 403 / 404)
        assertThrows(DomainException.class, () ->
                financeService.billSingleSession(null, therapistAuth)
        );
        assertThrows(DomainException.class, () ->
                financeService.billSingleSession(new SessionBillingRequestDto(null, null, null, null, null, null, null, null), therapistAuth)
        );
        assertThrows(DomainException.class, () ->
                financeService.billSingleSession(new SessionBillingRequestDto("   ", null, null, null, null, null, null, null), therapistAuth)
        );
        assertThrows(DomainException.class, () ->
                financeService.billSingleSession(new SessionBillingRequestDto("not-a-uuid", null, null, null, null, null, null, null), therapistAuth)
        );
        assertThrows(DomainException.class, () ->
                financeService.billSingleSession(new SessionBillingRequestDto(clientA.toString(), null, null, null, null, null, null, null), therapistAuth)
        );
        assertThrows(DomainException.class, () ->
                financeService.billSingleSession(new SessionBillingRequestDto(clientA.toString(), BigDecimal.ZERO, null, null, null, null, null, null), therapistAuth)
        );
        assertThrows(DomainException.class, () ->
                financeService.topUpPrepaidCard(null, therapistAuth)
        );
        assertThrows(DomainException.class, () ->
                financeService.consumePrepaidClip(null, therapistAuth)
        );
        assertThrows(DomainException.class, () ->
                financeService.createSubscription(null, therapistAuth)
        );
        assertThrows(DomainException.class, () ->
                financeService.createInstallmentPlan(null, therapistAuth)
        );
        assertThrows(DomainException.class, () ->
                financeService.processVippsCheckout(null, therapistAuth)
        );
        assertThrows(DomainException.class, () ->
                financeService.refundInvoice("UNKNOWN-INV", null, therapistAuth)
        );
        assertThrows(DomainException.class, () ->
                financeService.repayInstallment("UNKNOWN-LOAN", null, therapistAuth)
        );
        assertThrows(DomainException.class, () ->
                financeService.getCommitSnapshot("deadbeef", therapistAuth)
        );

        // Auth edge cases (null auth, non-Jwt principal, null subject, invalid UUID subject, forbidden role)
        assertThrows(DomainException.class, () ->
                financeService.getGeneralLedgerSummary(null)
        );
        Authentication stringPrincipalAuth = new UsernamePasswordAuthenticationToken("plain-string", "pw", List.of());
        assertThrows(DomainException.class, () ->
                financeService.getGeneralLedgerSummary(stringPrincipalAuth)
        );
        Authentication nullSubAuth = createJwtAuth(null, "No Sub", "therapist");
        assertThrows(DomainException.class, () ->
                financeService.getGeneralLedgerSummary(nullSubAuth)
        );
        Jwt badUuidJwt = new Jwt(
                "tok",
                Instant.now().minusSeconds(5),
                Instant.now().plusSeconds(60),
                Map.of("alg", "none"),
                Map.of("sub", "not-a-valid-uuid")
        );
        Authentication badUuidAuth = new UsernamePasswordAuthenticationToken(badUuidJwt, "tok", List.of());
        assertThrows(DomainException.class, () ->
                financeService.getGeneralLedgerSummary(badUuidAuth)
        );
        assertThrows(DomainException.class, () ->
                financeService.getGeneralLedgerSummary(clientAAuth)
        );
        assertThrows(DomainException.class, () ->
                financeService.getClientFinanceOverview(clientB, clientAAuth)
        );

        // Remote HTTP 500 error & network error handling in KillBillClient and FineractClient
        int port = mockServer.getAddress().getPort();
        String baseUrl = "http://127.0.0.1:" + port;
        mockStatusCode.set(500);
        killBillClient.setRemoteConfiguration(baseUrl, true);
        fineractClient.setRemoteConfiguration(baseUrl, true);

        assertThrows(IllegalStateException.class, () ->
                killBillClient.ensureAccount(UUID.randomUUID(), "DKK", "tester")
        );
        assertThrows(IllegalStateException.class, () ->
                fineractClient.postJournalEntry("1100", "4100", BigDecimal.TEN, "DKK", "ref", "err")
        );

        // Unreachable port triggers catch (Exception e)
        killBillClient.setRemoteConfiguration("http://127.0.0.1:1", true);
        fineractClient.setRemoteConfiguration("http://127.0.0.1:1", true);
        assertThrows(IllegalStateException.class, () ->
                killBillClient.ensureAccount(UUID.randomUUID(), "DKK", "tester")
        );
        assertThrows(IllegalStateException.class, () ->
                fineractClient.postJournalEntry("1100", "4100", BigDecimal.TEN, "DKK", "ref", "err")
        );

        // FinanceGitService error branches when repoPath is a regular file instead of directory
        Path regularFile = tempDir.resolve("not-a-dir.txt");
        Files.writeString(regularFile, "file");
        FinanceGitService brokenGitService = new FinanceGitService();
        ReflectionTestUtils.setField(brokenGitService, "repoPath", regularFile.toString());
        assertThrows(IllegalStateException.class, brokenGitService::init);
        assertThrows(IllegalStateException.class, () ->
                brokenGitService.commitFinancialVoucher(clientA, "ERR", "msg", "md", "author", null)
        );

        // Verify real Git branches exist for general-ledger and clientA
        List<String> financeBranches = financeGitService.listBranches();
        assertTrue(financeBranches.contains(FinanceGitService.GENERAL_LEDGER_BRANCH));
        assertTrue(financeBranches.contains(FinanceGitService.CLIENT_BRANCH_PREFIX + clientA));

        // Force readBranchHistory & listBranches exception by setting null git
        ReflectionTestUtils.setField(financeGitService, "git", null);
        assertThrows(IllegalStateException.class, () ->
                financeGitService.getClientFinanceHistory(clientA)
        );
        assertThrows(IllegalStateException.class, financeGitService::listBranches);

        // Exercise all Java Record DTOs in FinanceFeature
        UUID id1 = UUID.randomUUID();
        InvoiceDto invDto = new InvoiceDto(id1, clientA, UUID.randomUUID(), UUID.randomUUID(), "INV-1", BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.TEN, "DKK", "PAID", "h1", "now");
        assertEquals(id1, invDto.id());
        PaymentDto payDto = new PaymentDto(id1, id1, clientA, BigDecimal.TEN, "CARD", "COMPLETED", "h2", "now");
        assertEquals(id1, payDto.id());
        RefundDto refDto = new RefundDto(id1, id1, clientA, BigDecimal.ONE, "Reason", "REFUNDED", "h3", "now");
        assertEquals(id1, refDto.id());
        FinancialVoucherDto voucherDto = new FinancialVoucherDto(id1, clientA, "INVOICE", "Sum", "## MD", "Author", "h1", null);
        assertEquals(id1, voucherDto.id());
        LedgerSummaryDto ledgerDto = new LedgerSummaryDto(id1, clientA, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.ZERO, 1, 2);
        assertEquals(id1, ledgerDto.id());
    }

    @Test
    void testRootInvoiceListAndCreateEndpoints() throws Exception {
        // Root GET /api/v1/finance & POST /api/v1/finance (listInvoices & createInvoice)
        Authentication therapistJwtAuth = createJwtAuth(therapistUuid, "Behandler Bo", "therapist");
        Authentication clientAJwtAuth = createJwtAuth(clientA, "Anders Sand", "client");
        Authentication clientBJwtAuth = createJwtAuth(clientB, "Anden Klient", "client");
        financeService.resetAll();

        ResponseEntity<FinanceInvoiceItemDto> createdA = financeController.createInvoice(
                new SessionBillingRequestDto(clientA.toString(), null, new BigDecimal("2"), null, "Session A", null, null, null),
                therapistJwtAuth
        );
        assertEquals(HttpStatus.CREATED, createdA.getStatusCode());
        assertNotNull(createdA.getBody().id());
        assertEquals(new BigDecimal("2"), createdA.getBody().amountGrossDkk());

        ResponseEntity<FinanceInvoiceItemDto> createdB = financeController.createInvoice(
                new SessionBillingRequestDto(clientB.toString(), new BigDecimal("3"), null, null, "Session B", null, null, null),
                therapistJwtAuth
        );
        assertEquals(HttpStatus.CREATED, createdB.getStatusCode());

        List<FinanceInvoiceItemDto> therapistInvoices = financeController.listInvoices(therapistJwtAuth).getBody();
        assertNotNull(therapistInvoices);
        assertEquals(2, therapistInvoices.size());

        List<FinanceInvoiceItemDto> clientAInvoices = financeController.listInvoices(clientAJwtAuth).getBody();
        assertNotNull(clientAInvoices);
        assertEquals(1, clientAInvoices.size());
        assertEquals("Session A", clientAInvoices.get(0).description());

        List<FinanceInvoiceItemDto> clientBInvoices = financeController.listInvoices(clientBJwtAuth).getBody();
        assertNotNull(clientBInvoices);
        assertEquals(1, clientBInvoices.size());
    }

    @Test
    void testVippsMobilePayOsgiCheckoutAccessRoutingAndRemoteBranches() throws Exception {
        int port = mockServer.getAddress().getPort();
        String baseUrl = "http://127.0.0.1:" + port;
        AtomicBoolean returnInitialCharge = new AtomicBoolean(true);
        mockServer.removeContext("/");
        mockServer.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String json;
            if ("/accesstoken/get".equals(path)) {
                json = "{\"access_token\":\"vipps-live-token\"}";
            } else if ("/recurring/v3/agreements".equals(path)) {
                json = returnInitialCharge.getAndSet(false)
                        ? "{\"agreementId\":\"AGR-LIVE-1\",\"chargeId\":\"CHG-LIVE-1\",\"vippsConfirmationUrl\":\"https://landing.vipps.no/agr-1\"}"
                        : "{\"agreementId\":\"AGR-LIVE-2\"}";
            } else if ("/epayment/v1/payments".equals(path)) {
                json = "{\"reference\":\"EPAY-LIVE-1\",\"redirectUrl\":\"https://landing.vipps.no/epay-1\"}";
            } else if (path.endsWith("/charges")) {
                json = "{\"chargeId\":\"CHG-LIVE-NEXT\"}";
            } else {
                json = "{\"status\":\"STOPPED\"}";
            }
            byte[] resp = json.getBytes();
            exchange.sendResponseHeaders(mockStatusCode.get(), resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        vippsPlugin.setRemoteConfiguration(baseUrl, true);
        mockStatusCode.set(200);
        financeService.resetAll();

        Authentication therapistAuth = createJwtAuth(therapistUuid, "Behandler Bo", "therapist");
        Authentication clientAAuth = createJwtAuth(clientA, "Anders Sand", "client");
        Authentication clientBAuth = createJwtAuth(clientB, "Client B", "client");

        // 0. Static helpers, null/blank MSISDN & single shared MSN override
        assertEquals("4520123456", VippsMobilePayOsgiPlugin.normalizeMsisdn(null));
        assertEquals("4520123456", VippsMobilePayOsgiPlugin.normalizeMsisdn("   "));
        assertEquals("4540112233", VippsMobilePayOsgiPlugin.normalizeMsisdn("40112233"));
        assertEquals("4520123456", VippsMobilePayOsgiPlugin.normalizeMsisdn("+4520123456"));
        assertEquals("", VippsMobilePayOsgiPlugin.sanitizeJson(null));
        assertEquals("fb", VippsMobilePayOsgiPlugin.extractJsonField(Pattern.compile("\"k\":\"([^\"]+)\""), null, "fb"));
        assertEquals("fb", VippsMobilePayOsgiPlugin.extractJsonField(Pattern.compile("\"k\":\"([^\"]+)\""), "{}", "fb"));

        vippsPlugin.setSingleMerchantSerialNumber("554433");
        ResponseEntity<VippsConfigDto> singleMsnCfg = financeController.getVippsConfig(clientAAuth);
        assertEquals("73N37", singleMsnCfg.getBody().merchantName());
        assertEquals("46688244", singleMsnCfg.getBody().merchantCvr());
        assertEquals("554433", singleMsnCfg.getBody().clinicVippsMsn());
        vippsPlugin.setSingleMerchantSerialNumber(null);

        // 1. Public config endpoint (with default MSN tiers restored)
        ResponseEntity<VippsConfigDto> cfgResp = financeController.getVippsConfig(clientAAuth);
        assertEquals(HttpStatus.OK, cfgResp.getStatusCode());
        assertEquals("com.platform.killbill.vipps-mobilepay-plugin", cfgResp.getBody().bundleSymbolicName());

        // 2. Client A purchases THERAPIST_ACCESS (4 DKK) via MOBILEPAY (returns initialCharge + vippsConfirmationUrl)
        VippsCheckoutRequestDto therapistCheckout = new VippsCheckoutRequestDto(
                null, "THERAPIST_ACCESS", null, null, "MOBILEPAY", null, null, "+4520123456", null, null, null
        );
        ResponseEntity<VippsCheckoutReceiptDto> tResp = financeController.vippsCheckout(therapistCheckout, clientAAuth);
        assertEquals(HttpStatus.CREATED, tResp.getStatusCode());
        assertEquals("DK8130000012345678", tResp.getBody().payoutIban());
        assertEquals("700101", tResp.getBody().vippsMsn());
        assertEquals("THERAPIST", tResp.getBody().grantedRole());
        assertEquals("https://landing.vipps.no/agr-1", tResp.getBody().redirectUrl());
        assertTrue(vippsPlugin.hasPlatformAccess(clientA));
        assertEquals(HttpStatus.OK, financeController.getGeneralLedgerSummary(clientAAuth).getStatusCode());

        String therapistAgreementId = tResp.getBody().agreementId();
        ResponseEntity<VippsAgreementItemDto> chargedResp = financeController.chargeVippsAgreement(therapistAgreementId, clientAAuth);
        assertEquals(HttpStatus.OK, chargedResp.getStatusCode());
        assertEquals(2, chargedResp.getBody().chargeCount());

        // 3. Purchase MANAGEMENT_ACCESS (5 DKK, hits fallback /charges when initialChargeId absent),
        //    SUBSCRIPTION (omitted amount -> 3.00 DKK), CLIP_CARD (3.00 DKK CARD), SESSION_INVOICE (omitted amount -> 2.00 DKK WALLET)
        ResponseEntity<VippsCheckoutReceiptDto> mgmtResp = financeController.vippsCheckout(
                new VippsCheckoutRequestDto(
                        therapistUuid.toString(), "MANAGEMENT_ACCESS", null, null, "CREDIT_CARD",
                        null, null, null, "tok_card_mgmt_4242", "4242", null
                ),
                therapistAuth
        );
        assertEquals("DK9230000087654321", mgmtResp.getBody().payoutIban());
        assertEquals("700202", mgmtResp.getBody().vippsMsn());
        assertEquals("ADMIN", mgmtResp.getBody().grantedRole());

        ResponseEntity<VippsCheckoutReceiptDto> subResp = financeController.vippsCheckout(
                new VippsCheckoutRequestDto(
                        null, "SUBSCRIPTION", null, null, "MOBILEPAY", null, null, "40112233", null, null, null
                ),
                clientBAuth
        );
        assertEquals(HttpStatus.CREATED, subResp.getStatusCode());
        assertEquals(FinanceFeature.PRICE_SUBSCRIPTION_DKK, subResp.getBody().amountDkk());
        String subAgreementId = subResp.getBody().agreementId();

        ResponseEntity<VippsCheckoutReceiptDto> clipResp = financeController.vippsCheckout(
                new VippsCheckoutRequestDto(
                        clientB.toString(), "CLIP_CARD", new BigDecimal("3.00"), null, "CREDIT_CARD",
                        null, 5, null, "tok_card_clip_1234", "1234", "Mastercard"
                ),
                clientBAuth
        );
        assertEquals(HttpStatus.CREATED, clipResp.getStatusCode());

        ResponseEntity<VippsCheckoutReceiptDto> clipDefaultResp = financeController.vippsCheckout(
                new VippsCheckoutRequestDto(
                        clientB.toString(), "CLIP_CARD", new BigDecimal("3.00"), null, "CREDIT_CARD",
                        null, null, null, "tok_card_clip_1234", "1234", "Mastercard"
                ),
                clientBAuth
        );
        assertEquals(HttpStatus.CREATED, clipDefaultResp.getStatusCode());
        assertNotNull(ReflectionTestUtils.invokeMethod(FinanceService.class, "toVippsAgreementItemDto", Map.of()));

        ResponseEntity<VippsCheckoutReceiptDto> sessionResp = financeController.vippsCheckout(
                new VippsCheckoutRequestDto(
                        clientB.toString(), "SESSION_INVOICE", null, null, "MOBILEPAY",
                        null, null, "30405060", null, null, null
                ),
                clientBAuth
        );
        assertEquals(HttpStatus.CREATED, sessionResp.getStatusCode());
        assertEquals(FinanceFeature.PRICE_SINGLE_SESSION_DKK, sessionResp.getBody().amountDkk());
        assertEquals("https://landing.vipps.no/epay-1", sessionResp.getBody().redirectUrl());

        // Cancel one subscription agreement (exercises both matching & non-matching subscription loop branches)
        ResponseEntity<VippsAgreementItemDto> cancelResp = financeController.cancelVippsAgreement(therapistAgreementId, clientAAuth);
        assertEquals("STOPPED", cancelResp.getBody().status());
        ResponseEntity<VippsAgreementItemDto> cancelSubResp = financeController.cancelVippsAgreement(subAgreementId, clientBAuth);
        assertEquals("STOPPED", cancelSubResp.getBody().status());

        // Exercise Jackson serialization on Vipps DTOs to cover every record accessor
        ObjectMapper mapper = new JsonMapper();
        assertTrue(mapper.writeValueAsString(cfgResp.getBody()).contains("THERAPIST_ACCESS"));
        assertTrue(mapper.writeValueAsString(tResp.getBody()).contains("THERAPIST"));
        assertTrue(mapper.writeValueAsString(clipResp.getBody()).contains("prepaidSavings"));
        assertTrue(mapper.writeValueAsString(cancelResp.getBody()).contains("STOPPED"));

        // Direct KillBillClient.cancelSubscription null/blank guards + multiple subs branch
        killBillClient.cancelSubscription(clientA, null, "tester");
        killBillClient.cancelSubscription(clientA, "   ", "tester");
        killBillClient.createSubscription(clientB, "extra-plan", BigDecimal.TEN, "DKK", "tester");
        killBillClient.cancelSubscription(clientB, "NON-MATCHING-SUB", "tester");

        // Stopped agreement cannot be charged again (400)
        assertThrows(DomainException.class, () ->
                financeController.chargeVippsAgreement(therapistAgreementId, clientAAuth)
        );

        // Missing agreement returns 404 on both charge and cancel & attachCommitHash no-ops safely
        vippsPlugin.attachCommitHash("MISSING-AGR", "abc12345");
        assertThrows(DomainException.class, () -> financeController.chargeVippsAgreement("MISSING-AGR", clientAAuth));
        assertThrows(DomainException.class, () -> financeController.cancelVippsAgreement("MISSING-AGR", clientAAuth));
        assertThrows(DomainException.class, () -> vippsPlugin.chargeRecurringAgreement("MISSING-AGR"));
        assertThrows(DomainException.class, () -> vippsPlugin.cancelAgreement("MISSING-AGR"));

        // Validation guards in VippsMobilePayOsgiPlugin
        assertThrows(DomainException.class, () -> vippsPlugin.resolveSpec(null, BigDecimal.TEN, "Plan"));
        assertThrows(DomainException.class, () -> vippsPlugin.resolveSpec("UNKNOWN_TIER", BigDecimal.TEN, "Plan"));
        assertEquals("Vipps MobilePay (•••5678)", vippsPlugin.validateAndMaskInstrument(null, Map.of("phoneNumber", "+4512345678")));
        assertThrows(DomainException.class, () -> vippsPlugin.validateAndMaskInstrument("MOBILEPAY", Map.of("phoneNumber", "123")));
        assertThrows(DomainException.class, () -> vippsPlugin.validateAndMaskInstrument("CRYPTO", Map.of()));
        assertThrows(DomainException.class, () -> vippsPlugin.validateAndMaskInstrument("CREDIT_CARD", Map.of("cardToken", "  ")));
        assertThrows(DomainException.class, () -> vippsPlugin.validateAndMaskInstrument("CREDIT_CARD", Map.of("cardToken", "4532015112830366", "cardLast4", "0366")));
        assertThrows(DomainException.class, () -> vippsPlugin.validateAndMaskInstrument("CREDIT_CARD", Map.of("cardToken", "tok_safe", "cardLast4", "12")));

        // Remote HTTP error handling on token endpoint & API endpoint + unreachable port
        mockStatusCode.set(500);
        assertThrows(IllegalStateException.class, () ->
                financeController.vippsCheckout(therapistCheckout, clientAAuth)
        );
        AtomicInteger callSeq = new AtomicInteger(0);
        vippsPlugin.setRemoteConfiguration(baseUrl, true);
        mockServer.removeContext("/");
        mockServer.createContext("/", exchange -> {
            int code = callSeq.getAndIncrement() == 0 ? 200 : 500;
            byte[] resp = "{\"access_token\":\"t\"}".getBytes();
            exchange.sendResponseHeaders(code, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        assertThrows(IllegalStateException.class, () ->
                financeController.vippsCheckout(therapistCheckout, clientAAuth)
        );
        vippsPlugin.setRemoteConfiguration("http://127.0.0.1:1", true);
        assertThrows(IllegalStateException.class, () ->
                financeController.vippsCheckout(therapistCheckout, clientAAuth)
        );

        // Exercise VippsAgreementDto record
        UUID agrUuid = UUID.randomUUID();
        VippsAgreementDto dto = new VippsAgreementDto(
                agrUuid, clientA, "AGR-1", "THERAPIST_ACCESS", "Therapist-adgang",
                FinanceFeature.PRICE_THERAPIST_ACCESS_DKK, "DKK", "MOBILEPAY",
                "Vipps MobilePay (•••3456)", "DK8130000012345678", "700101",
                "THERAPIST", "ACTIVE", "abc12345"
        );
        assertEquals(agrUuid, dto.id());
        assertEquals("AGR-1", dto.agreementId());
    }
}
