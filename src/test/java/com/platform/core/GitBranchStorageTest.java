package com.platform.core;

import com.platform.core.GitBranchStorage.BranchCommit;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.RefUpdate;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GitBranchStorageTest {

    @Test
    void validatesAndNormalizesGitBranchNamesAndBoundedCacheEviction() {
        assertEquals("main", GitBranchStorage.normalizeBranchName(null));
        assertEquals("main", GitBranchStorage.normalizeBranchName("   "));
        assertEquals("trauma", GitBranchStorage.normalizeBranchName("refs/heads/trauma"));
        assertEquals("clients/abc-123", GitBranchStorage.normalizeBranchName("  clients/abc-123  "));

        assertThrows(IllegalArgumentException.class, () -> GitBranchStorage.normalizeBranchName("../escape"));
        assertThrows(IllegalArgumentException.class, () -> GitBranchStorage.normalizeBranchName("bad branch name"));

        Map<String, String> cache = GitBranchStorage.createBoundedCache(2);
        cache.put("k1", "v1");
        cache.put("k2", "v2");
        cache.put("k3", "v3");
        assertEquals(2, cache.size());
        assertFalse(cache.containsKey("k1"));
        assertTrue(cache.containsKey("k2"));
        assertTrue(cache.containsKey("k3"));
    }

    @Test
    void verifiesAtomicRefUpdateResults() throws Exception {
        GitBranchStorage.verifyRefUpdateResult(RefUpdate.Result.NEW, "refs/heads/main");
        GitBranchStorage.verifyRefUpdateResult(RefUpdate.Result.FAST_FORWARD, "refs/heads/main");
        assertThrows(
                IOException.class,
                () -> GitBranchStorage.verifyRefUpdateResult(RefUpdate.Result.LOCK_FAILURE, "refs/heads/main")
        );
    }

    @Test
    void persistsIsolatedRealBranchesWithFsyncStaleLockCleanupAndVirtualThreadConcurrency() throws Exception {
        Path repoDir = Files.createTempDirectory("git-branch-storage-test-");
        GitBranchStorage storage = new GitBranchStorage();
        Git git = storage.initRepository(repoDir.toString());

        try {
            assertTrue(git.getRepository().getConfig().getBoolean("core", "fsyncObjectFiles", false));
            assertTrue(git.getRepository().getConfig().getBoolean("core", "fsyncRefFiles", false));
            assertEquals(0, git.getRepository().getConfig().getInt("gc", "auto", -1));

            // Create stale index.lock and re-open existing repository
            Path lockFile = repoDir.resolve(".git").resolve("index.lock");
            Files.writeString(lockFile, "stale");
            git.close();
            git = storage.initRepository(repoDir.toString());
            assertFalse(Files.exists(lockFile));

            // Commit 1 on main (parentId == null)
            String h1 = storage.appendAndCommit(
                    git, "main", Map.of("patient-1.md", "Main Entry 1\n"), "Client", "c@local", "First main"
            );
            assertEquals(8, h1.length());

            // Commit 2 on main (parentId != null): updates patient-1.md AND preserves unrelated file
            storage.appendAndCommit(
                    git, "main", Map.of("other.md", "Other File\n"), "Client", "c@local", "Add other"
            );
            String h3 = storage.appendAndCommit(
                    git, "main", Map.of("patient-1.md", "Main Entry 2\n"), "Client", "c@local", "Second main"
            );
            assertEquals(8, h3.length());

            // Commit on separate real branch 'trauma' — isolated from 'main'
            storage.appendAndCommit(
                    git, "trauma", Map.of("patient-1.md", "Trauma Entry 1\n"), "Client", "c@local", "First trauma"
            );
            storage.appendAndCommit(
                    git, "empty-branch", Map.of("unrelated.md", "Only unrelated\n"), "Client", "c@local", "Unrelated"
            );

            assertNotNull(git.getRepository().exactRef("refs/heads/main"));
            assertNotNull(git.getRepository().exactRef("refs/heads/trauma"));
            assertEquals(List.of("empty-branch", "main", "trauma"), storage.listBranches(git));

            String mainContent = storage.readFileFromBranch(git, "main", "patient-1.md");
            String traumaContent = storage.readFileFromBranch(git, "trauma", "patient-1.md");
            assertTrue(mainContent.contains("Main Entry 1") && mainContent.contains("Main Entry 2"));
            assertFalse(mainContent.contains("Trauma Entry 1"));
            assertTrue(traumaContent.contains("Trauma Entry 1"));
            assertFalse(traumaContent.contains("Main Entry 1"));
            assertEquals("Other File\n", storage.readFileFromBranch(git, "main", "other.md"));
            assertEquals("", storage.readFileFromBranch(git, "nonexistent", "patient-1.md"));
            assertEquals("", storage.readFileFromBranch(git, "empty-branch", "patient-1.md"));

            String across = storage.readFileAcrossBranches(git, "patient-1.md");
            assertTrue(across.contains("Main Entry 1") && across.contains("Trauma Entry 1"));

            List<BranchCommit> allCommits = storage.readBranchCommits(git, "patient-1.md", null);
            assertEquals(3, allCommits.size());
            List<BranchCommit> emptyFilterCommits = storage.readBranchCommits(git, "patient-1.md", List.of());
            assertEquals(3, emptyFilterCommits.size());
            List<BranchCommit> traumaOnly = storage.readBranchCommits(git, "patient-1.md", List.of("trauma", "does-not-exist"));
            assertEquals(1, traumaOnly.size());
            assertEquals("trauma", traumaOnly.get(0).branch());

            // Concurrent Java 25 Virtual Threads committing to separate real Git branches
            final Git sharedGit = git;
            try (ExecutorService vt = Executors.newVirtualThreadPerTaskExecutor()) {
                List<Future<String>> futures = new ArrayList<>();
                for (int i = 0; i < 6; i++) {
                    final int idx = i;
                    futures.add(vt.submit(() -> storage.appendAndCommit(
                            sharedGit,
                            "vt/" + idx,
                            Map.of("patient-vt.md", "VT-" + idx + "\n"),
                            "VT",
                            "vt@local",
                            "VT commit " + idx
                    )));
                }
                for (int i = 0; i < 6; i++) {
                    assertEquals(8, futures.get(i).get(10, TimeUnit.SECONDS).length());
                    assertNotNull(sharedGit.getRepository().exactRef("refs/heads/vt/" + i));
                }
            }
        } finally {
            storage.close(git);
            storage.close(null);
        }
    }
}
