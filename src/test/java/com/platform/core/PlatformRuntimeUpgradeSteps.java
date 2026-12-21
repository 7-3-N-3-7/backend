package com.platform.core;

import com.platform.features.finance.FinanceFeature.FinanceGitService;
import com.zaxxer.hikari.HikariDataSource;
import io.cucumber.java.en.And;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import jakarta.servlet.ServletResponse;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.Repository;
import org.junit.jupiter.api.Assertions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.SpringBootVersion;
import org.springframework.core.env.Environment;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sql.DataSource;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Outer BDD step definitions for Issue #125:
 * Java 25 LTS, Spring Boot 4.2.1 (Jakarta EE 11), Virtual Threads, and Bounded HikariCP Pooling.
 */
public class PlatformRuntimeUpgradeSteps {

    @Autowired
    private Environment environment;

    @Autowired(required = false)
    private DataSource dataSource;

    @Autowired(required = false)
    @Qualifier("applicationTaskExecutor")
    private AsyncTaskExecutor applicationTaskExecutor;

    private final List<String> buildConfigViolations = new ArrayList<>();
    private final List<String> runtimeViolations = new ArrayList<>();
    private final List<String> virtualThreadViolations = new ArrayList<>();
    private final List<String> poolConfigViolations = new ArrayList<>();
    private final List<String> jgitBranchViolations = new ArrayList<>();
    private final List<String> jgitProductionViolations = new ArrayList<>();

    @Given("the backend Maven build, CI workflows, and Dockerfile are inspected")
    public void inspectBuildArtifacts() {
        buildConfigViolations.clear();
        runtimeViolations.clear();
    }

    @When("verifying the platform Java, Spring Boot, and Jakarta EE runtime baselines")
    public void verifyPlatformBaselines() throws Exception {
        Path pomPath = Path.of("pom.xml");
        if (!Files.exists(pomPath)) {
            buildConfigViolations.add("Missing backend/pom.xml");
        } else {
            String pom = Files.readString(pomPath);
            if (!pom.contains("<artifactId>spring-boot-starter-parent</artifactId>")
                    || !Pattern.compile("<artifactId>spring-boot-starter-parent</artifactId>\\s*<version>4\\.2\\.1</version>")
                    .matcher(pom).find()) {
                buildConfigViolations.add("pom.xml spring-boot-starter-parent is not 4.2.1");
            }
            if (!pom.contains("<java.version>25</java.version>")) {
                buildConfigViolations.add("pom.xml <java.version> is not 25");
            }
            if (!Pattern.compile("<jdk>\\s*<version>25</version>\\s*</jdk>").matcher(pom).find()) {
                buildConfigViolations.add("pom.xml maven-toolchains-plugin JDK version is not 25");
            }
            if (!Pattern.compile("<artifactId>jacoco-maven-plugin</artifactId>\\s*<version>0\\.8\\.(1[4-9]|[2-9]\\d)</version>")
                    .matcher(pom).find()) {
                buildConfigViolations.add("pom.xml jacoco-maven-plugin must be >= 0.8.14 for Java 25 class files");
            }
        }

        Path dockerfilePath = Path.of("Dockerfile");
        if (Files.exists(dockerfilePath)) {
            String dockerfile = Files.readString(dockerfilePath);
            if (!dockerfile.contains("maven:3.9-eclipse-temurin-25")) {
                buildConfigViolations.add("Dockerfile build stage does not use maven:3.9-eclipse-temurin-25");
            }
            if (!dockerfile.contains("<provides><version>25</version></provides>")) {
                buildConfigViolations.add("Dockerfile toolchains.xml does not provide JDK 25");
            }
            if (!dockerfile.contains("eclipse-temurin:25-jre")) {
                buildConfigViolations.add("Dockerfile runtime stage does not use eclipse-temurin:25-jre");
            }
        }

        Path workflowsDir = Path.of("..", ".github", "workflows");
        if (Files.isDirectory(workflowsDir)) {
            for (String wf : List.of(
                    "sdlc-verify-and-sync.yml",
                    "sdlc-openapi-sync.yml",
                    "sdlc-release-and-ghcr.yml"
            )) {
                Path wfPath = workflowsDir.resolve(wf);
                if (Files.exists(wfPath)) {
                    String content = Files.readString(wfPath);
                    if (!content.contains("java-version: \"25\"")) {
                        buildConfigViolations.add(wf + " does not configure java-version: \"25\"");
                    }
                    if (!content.contains("<provides><version>25</version></provides>")) {
                        buildConfigViolations.add(wf + " does not configure Maven JDK 25 toolchain");
                    }
                }
            }
        }

        // Active JVM, Spring Boot, and Jakarta EE 11 runtime verification
        int jvmFeature = Runtime.version().feature();
        if (jvmFeature != 25) {
            runtimeViolations.add("Active JVM feature version is " + jvmFeature + " (expected 25)");
        }
        String bootVersion = SpringBootVersion.getVersion();
        if (bootVersion == null || !bootVersion.startsWith("4.2.")) {
            runtimeViolations.add("Active Spring Boot version is " + bootVersion + " (expected 4.2.x)");
        }
        try {
            Class.forName("jakarta.persistence.PersistenceConfiguration");
        } catch (ClassNotFoundException e) {
            runtimeViolations.add("Jakarta Persistence 3.2 (Jakarta EE 11) API PersistenceConfiguration is missing");
        }
        try {
            ServletResponse.class.getMethod("setCharacterEncoding", Charset.class);
        } catch (NoSuchMethodException e) {
            runtimeViolations.add("Jakarta Servlet 6.1 (Jakarta EE 11) API ServletResponse#setCharacterEncoding(Charset) is missing");
        }
        try {
            Class.forName("jakarta.validation.Validation");
        } catch (ClassNotFoundException e) {
            runtimeViolations.add("Jakarta Validation 3.1 (Jakarta EE 11) API is missing");
        }
    }

    @Then("Maven, CI pipelines, and Dockerfiles should all target Java 25 and Spring Boot 4.2.1")
    public void assertBuildFilesUpgraded() {
        Assertions.assertTrue(
                buildConfigViolations.isEmpty(),
                "Build/CI/Docker upgrade violations:\n - " + String.join("\n - ", buildConfigViolations)
        );
    }

    @And("the active backend runtime should run on Java 25 with Spring Boot 4.2 and Jakarta EE 11 specifications")
    public void assertRuntimeUpgraded() {
        Assertions.assertTrue(
                runtimeViolations.isEmpty(),
                "Runtime baseline violations:\n - " + String.join("\n - ", runtimeViolations)
        );
    }

    @Given("the backend concurrency and database connection pool configuration is loaded")
    public void loadConcurrencyAndPoolConfig() {
        virtualThreadViolations.clear();
        poolConfigViolations.clear();
    }

    @When("inspecting Virtual Threads execution, JPA open-in-view, and HikariCP pool limits against production PostgreSQL max_connections")
    public void inspectVirtualThreadsAndPoolConfig() throws Exception {
        boolean virtualThreadsEnabled = Boolean.parseBoolean(
                environment.getProperty("spring.threads.virtual.enabled", "false")
        );
        if (!virtualThreadsEnabled) {
            virtualThreadViolations.add("spring.threads.virtual.enabled is not true");
        }

        if (applicationTaskExecutor == null) {
            virtualThreadViolations.add("applicationTaskExecutor bean is missing");
        } else {
            Boolean ranOnVirtualThread = applicationTaskExecutor.submit(() -> {
                try {
                    Method isVirtual = Thread.class.getMethod("isVirtual");
                    return (Boolean) isVirtual.invoke(Thread.currentThread());
                } catch (NoSuchMethodException e) {
                    return false;
                }
            }).get(5, TimeUnit.SECONDS);
            if (!Boolean.TRUE.equals(ranOnVirtualThread)) {
                virtualThreadViolations.add("applicationTaskExecutor did not execute task on a JVM virtual thread");
            }
        }

        boolean openInView = Boolean.parseBoolean(
                environment.getProperty("spring.jpa.open-in-view", "true")
        );
        if (openInView) {
            poolConfigViolations.add("spring.jpa.open-in-view must be false when using Virtual Threads");
        }

        if (!(dataSource instanceof HikariDataSource hikari)) {
            poolConfigViolations.add("Active DataSource is not a HikariDataSource");
            return;
        }

        int prodMaxConnections = resolveProdBusinessPostgresMaxConnections();
        int maxPoolSize = hikari.getMaximumPoolSize();
        int minIdle = hikari.getMinimumIdle();
        long connectionTimeout = hikari.getConnectionTimeout();
        long leakThreshold = hikari.getLeakDetectionThreshold();

        if (!"edujournal-hikari-pool".equals(hikari.getPoolName())) {
            poolConfigViolations.add("Expected HikariCP pool name 'edujournal-hikari-pool' but got '" + hikari.getPoolName() + "'");
        }
        if (maxPoolSize <= 0 || maxPoolSize > 20) {
            poolConfigViolations.add("HikariCP maximum-pool-size (" + maxPoolSize + ") must be within 1..20");
        }
        if (prodMaxConnections > 0 && maxPoolSize >= prodMaxConnections - 10) {
            poolConfigViolations.add("HikariCP maximum-pool-size (" + maxPoolSize
                    + ") does not leave sufficient headroom below production PostgreSQL max_connections (" + prodMaxConnections + ")");
        }
        if (minIdle < 1 || minIdle > maxPoolSize) {
            poolConfigViolations.add("HikariCP minimum-idle (" + minIdle + ") must be between 1 and maximum-pool-size (" + maxPoolSize + ")");
        }
        if (connectionTimeout <= 0 || connectionTimeout > 5000) {
            poolConfigViolations.add("HikariCP connection-timeout (" + connectionTimeout + "ms) must be <= 5000ms to fail fast under virtual thread load");
        }
        if (leakThreshold <= 0) {
            poolConfigViolations.add("HikariCP leak-detection-threshold must be > 0 to detect pinned/leaked connections");
        }
    }

    private int resolveProdBusinessPostgresMaxConnections() throws Exception {
        Path composeProd = Path.of("..", "docker-compose.prod.yml");
        if (!Files.exists(composeProd)) {
            return 40;
        }
        String content = Files.readString(composeProd);
        int businessDbIndex = content.indexOf("business-db:");
        String searchRegion = businessDbIndex >= 0 ? content.substring(businessDbIndex) : content;
        Matcher matcher = Pattern.compile("max_connections=(\\d+)").matcher(searchRegion);
        if (matcher.find()) {
            return Integer.parseInt(matcher.group(1));
        }
        return 40;
    }

    @Then("Spring Virtual Threads should be enabled and execute tasks on virtual threads")
    public void assertVirtualThreadsEnabled() {
        Assertions.assertTrue(
                virtualThreadViolations.isEmpty(),
                "Virtual Threads violations:\n - " + String.join("\n - ", virtualThreadViolations)
        );
    }

    @And("JPA open-in-view should be disabled and HikariCP maximum pool size should be bounded safely below PostgreSQL max_connections with fast connection timeout and leak detection")
    public void assertHikariPoolBounded() {
        Assertions.assertTrue(
                poolConfigViolations.isEmpty(),
                "HikariCP / Open-in-View violations:\n - " + String.join("\n - ", poolConfigViolations)
        );
    }

    @Given("the JGit journal and finance repositories are initialized")
    public void initJgitProductionCheck() {
        jgitBranchViolations.clear();
        jgitProductionViolations.clear();
    }

    @When("committing journal entries across multiple branches and recording financial vouchers under concurrent Virtual Threads")
    @SuppressWarnings("unchecked")
    public void exerciseJgitRealBranchesAndProductionSafety() throws Exception {
        Path journalDir = Files.createTempDirectory("bdd-jgit-journal-");
        Path financeDir = Files.createTempDirectory("bdd-jgit-finance-");

        Class<?> journalGitClass = Class.forName("com.platform.features.journal.JournalFeature$JournalGitService");
        Constructor<?> ctor = journalGitClass.getDeclaredConstructor();
        ctor.setAccessible(true);
        Object journalGit = ctor.newInstance();
        ReflectionTestUtils.setField(journalGit, "repoPath", journalDir.toString());
        Method jInit = journalGitClass.getDeclaredMethod("init");
        jInit.setAccessible(true);
        jInit.invoke(journalGit);

        Method jCommit = journalGitClass.getDeclaredMethod(
                "commitJournalEntryWithHash", String.class, String.class, String.class, String.class, String.class
        );
        jCommit.setAccessible(true);
        Method jHistory = journalGitClass.getDeclaredMethod(
                "getCommitHistory",
                String.class, boolean.class, java.util.function.BiFunction.class,
                java.time.LocalDate.class, java.time.LocalDate.class, String.class, List.class
        );
        jHistory.setAccessible(true);
        Method jGetGit = journalGitClass.getDeclaredMethod("getGit");
        jGetGit.setAccessible(true);
        Method jClose = journalGitClass.getDeclaredMethod("close");
        jClose.setAccessible(true);

        FinanceGitService financeGit = new FinanceGitService();
        ReflectionTestUtils.setField(financeGit, "repoPath", financeDir.toString());
        financeGit.init();

        try {
            String patientId = UUID.randomUUID().toString();
            jCommit.invoke(journalGit, patientId, "MAIN_ONLY_SECRET_CONTENT", "Main entry", "Client", "main");
            jCommit.invoke(journalGit, patientId, "TRAUMA_ONLY_CONTENT", "Trauma entry", "Client", "trauma");

            Git jRawGit = (Git) jGetGit.invoke(journalGit);
            Repository jRepo = jRawGit.getRepository();
            if (jRepo.exactRef("refs/heads/main") == null) {
                jgitBranchViolations.add("Journal repo missing real Git branch refs/heads/main");
            }
            if (jRepo.exactRef("refs/heads/trauma") == null) {
                jgitBranchViolations.add("Journal repo missing real Git branch refs/heads/trauma");
            }

            // Branch isolation: trauma snapshot must never leak main branch content
            List<Map<String, String>> traumaHistory = (List<Map<String, String>>) jHistory.invoke(
                    journalGit, patientId, false, null, null, null, null, List.of("trauma")
            );
            if (traumaHistory.size() != 1) {
                jgitProductionViolations.add("Expected exactly 1 commit on 'trauma' branch, got " + traumaHistory.size());
            } else {
                String snap = traumaHistory.get(0).getOrDefault("snapshot", "");
                if (!snap.contains("TRAUMA_ONLY_CONTENT") || snap.contains("MAIN_ONLY_SECRET_CONTENT")) {
                    jgitProductionViolations.add("Journal 'trauma' branch snapshot leaked 'main' content or missed trauma content");
                }
            }

            // Durability settings in .git/config
            if (!jRepo.getConfig().getBoolean("core", "fsyncObjectFiles", false)) {
                jgitProductionViolations.add("Journal repo does not enable core.fsyncObjectFiles=true");
            }
            if (!jRepo.getConfig().getBoolean("core", "fsyncRefFiles", false)) {
                jgitProductionViolations.add("Journal repo does not enable core.fsyncRefFiles=true");
            }

            // Reject invalid Git branch ref traversal
            boolean rejectedInvalid = false;
            try {
                jCommit.invoke(journalGit, patientId, "bad", "bad", "Client", "../escape");
            } catch (Exception ex) {
                Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                if (cause instanceof IllegalArgumentException) {
                    rejectedInvalid = true;
                }
            }
            if (!rejectedInvalid) {
                jgitProductionViolations.add("Journal repo accepted invalid branch name '../escape' instead of rejecting with IllegalArgumentException");
            }

            // Concurrent Virtual Thread commits across 8 real Git branches
            try (ExecutorService vtExec = Executors.newVirtualThreadPerTaskExecutor()) {
                List<Future<String>> futures = new ArrayList<>();
                for (int i = 0; i < 8; i++) {
                    final int idx = i;
                    futures.add(vtExec.submit(() -> (String) jCommit.invoke(
                            journalGit, patientId, "VT_CONTENT_" + idx, "VT commit " + idx, "VT", "vt-branch-" + idx
                    )));
                }
                for (int i = 0; i < 8; i++) {
                    String hash = futures.get(i).get(10, TimeUnit.SECONDS);
                    if (hash == null || hash.length() < 8) {
                        jgitProductionViolations.add("Concurrent Virtual Thread commit returned invalid hash for vt-branch-" + i);
                    }
                    if (jRepo.exactRef("refs/heads/vt-branch-" + i) == null) {
                        jgitBranchViolations.add("Missing real Git branch refs/heads/vt-branch-" + i + " after concurrent Virtual Thread write");
                    }
                }
            }

            // Finance real Git branches: general-ledger + per-client branches
            UUID clientA = UUID.randomUUID();
            UUID clientB = UUID.randomUUID();
            String glHashA = financeGit.commitFinancialVoucher(clientA, "INVOICE", "Invoice A", "- 100 DKK", "Admin", null);
            String glHashB = financeGit.commitFinancialVoucher(clientB, "PAYMENT", "Payment B", "- 200 DKK", "Admin", glHashA);
            if (glHashB == null || glHashB.length() < 8) {
                jgitProductionViolations.add("Finance commit did not return a valid SHA hash");
            }

            Git fRawGit = (Git) ReflectionTestUtils.getField(financeGit, "git");
            Repository fRepo = fRawGit.getRepository();
            if (fRepo.exactRef("refs/heads/general-ledger") == null) {
                jgitBranchViolations.add("Finance repo missing real Git branch refs/heads/general-ledger");
            }
            if (fRepo.exactRef("refs/heads/clients/" + clientA) == null) {
                jgitBranchViolations.add("Finance repo missing real Git branch refs/heads/clients/" + clientA);
            }
            if (fRepo.exactRef("refs/heads/clients/" + clientB) == null) {
                jgitBranchViolations.add("Finance repo missing real Git branch refs/heads/clients/" + clientB);
            }
            if (!fRepo.getConfig().getBoolean("core", "fsyncObjectFiles", false)) {
                jgitProductionViolations.add("Finance repo does not enable core.fsyncObjectFiles=true");
            }
            if (!fRepo.getConfig().getBoolean("core", "fsyncRefFiles", false)) {
                jgitProductionViolations.add("Finance repo does not enable core.fsyncRefFiles=true");
            }
        } finally {
            jClose.invoke(journalGit);
            financeGit.close();
        }
    }

    @Then("real Git branch refs under refs\\/heads\\/ should exist for every journal branch, the general ledger, and each client finance ledger")
    public void assertRealGitBranchRefsExist() {
        Assertions.assertTrue(
                jgitBranchViolations.isEmpty(),
                "JGit real branch violations:\n - " + String.join("\n - ", jgitBranchViolations)
        );
    }

    @And("commits on separate Git branches should be isolated with atomic RefUpdate durability, fsync enabled, and safe concurrent reads and writes")
    public void assertJgitProductionReadiness() {
        Assertions.assertTrue(
                jgitProductionViolations.isEmpty(),
                "JGit production readiness violations:\n - " + String.join("\n - ", jgitProductionViolations)
        );
    }
}
