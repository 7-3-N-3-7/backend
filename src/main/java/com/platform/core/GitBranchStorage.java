package com.platform.core;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.dircache.DirCache;
import org.eclipse.jgit.dircache.DirCacheBuilder;
import org.eclipse.jgit.dircache.DirCacheEntry;
import org.eclipse.jgit.lib.CommitBuilder;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectInserter;
import org.eclipse.jgit.lib.ObjectLoader;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.lib.RefUpdate;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.lib.StoredConfig;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.eclipse.jgit.treewalk.filter.AndTreeFilter;
import org.eclipse.jgit.treewalk.filter.PathFilter;
import org.eclipse.jgit.treewalk.filter.TreeFilter;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * [Core: GitBranchStorage] Production-ready Eclipse JGit real-branch plumbing engine.
 *
 * <p>Architectural properties:
 * <ul>
 *   <li>Writes directly to real Git branch refs ({@code refs/heads/<branch>}) via in-memory
 *       {@link DirCache}, {@link ObjectInserter}, {@link CommitBuilder}, and atomic CAS
 *       {@link RefUpdate} — zero working-tree checkouts and zero cross-branch data leakage.</li>
 *   <li>Virtual-Thread-safe concurrency via {@link ReentrantReadWriteLock} (concurrent readers,
 *       serialized atomic branch ref updates).</li>
 *   <li>Crash-safe durability ({@code core.fsyncObjectFiles=true}, {@code core.fsyncRefFiles=true},
 *       {@code gc.auto=0}, and stale {@code index.lock} cleanup on startup).</li>
 *   <li>Strict Git ref-name validation preventing path traversal or malformed refs.</li>
 * </ul>
 */
public class GitBranchStorage {

    public static final String DEFAULT_BRANCH = "main";
    public static final int MAX_CACHE_ENTRIES = 512;

    public record BranchCommit(String branch, RevCommit commit, String snapshot) {}

    private final ReentrantReadWriteLock rwLock = new ReentrantReadWriteLock();

    public static String normalizeBranchName(String rawBranch) {
        if (rawBranch == null || rawBranch.isBlank()) {
            return DEFAULT_BRANCH;
        }
        String candidate = rawBranch.trim();
        if (candidate.startsWith(Constants.R_HEADS)) {
            candidate = candidate.substring(Constants.R_HEADS.length());
        }
        if (candidate.contains("..") || !Repository.isValidRefName(Constants.R_HEADS + candidate)) {
            throw new IllegalArgumentException("Invalid Git branch name: " + rawBranch);
        }
        return candidate;
    }

    public static <K, V> Map<K, V> createBoundedCache(int maxEntries) {
        return Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                return size() > maxEntries;
            }
        });
    }

    public Git initRepository(String repoPath) throws IOException, GitAPIException {
        rwLock.writeLock().lock();
        try {
            File repoDir = new File(repoPath);
            File gitDir = new File(repoDir, ".git");
            Git git;
            if (!gitDir.exists()) {
                Files.createDirectories(repoDir.toPath());
                git = Git.init()
                        .setDirectory(repoDir)
                        .setInitialBranch(DEFAULT_BRANCH)
                        .call();
            } else {
                Repository repository = new FileRepositoryBuilder()
                        .setGitDir(gitDir)
                        .readEnvironment()
                        .build();
                git = new Git(repository);
            }
            Files.deleteIfExists(gitDir.toPath().resolve("index.lock"));
            StoredConfig config = git.getRepository().getConfig();
            config.setBoolean("core", null, "fsyncObjectFiles", true);
            config.setBoolean("core", null, "fsyncRefFiles", true);
            config.setInt("gc", null, "auto", 0);
            config.save();
            return git;
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    public String appendAndCommit(
            Git git,
            String rawBranch,
            Map<String, String> filesToAppend,
            String authorName,
            String authorEmail,
            String commitMessage
    ) throws IOException {
        String branch = normalizeBranchName(rawBranch);
        rwLock.writeLock().lock();
        try {
            Repository repository = git.getRepository();
            String fullRef = Constants.R_HEADS + branch;
            Ref existingRef = repository.exactRef(fullRef);
            ObjectId parentId = existingRef != null ? existingRef.getObjectId() : null;

            Map<String, byte[]> existingBlobs = new LinkedHashMap<>();
            DirCache inCore = DirCache.newInCore();
            DirCacheBuilder builder = inCore.builder();

            if (parentId != null) {
                try (RevWalk revWalk = new RevWalk(repository);
                     TreeWalk treeWalk = new TreeWalk(repository)) {
                    RevCommit parentCommit = revWalk.parseCommit(parentId);
                    treeWalk.addTree(parentCommit.getTree());
                    treeWalk.setRecursive(true);
                    while (treeWalk.next()) {
                        String path = treeWalk.getPathString();
                        if (filesToAppend.containsKey(path)) {
                            existingBlobs.put(path, repository.open(treeWalk.getObjectId(0)).getBytes());
                        } else {
                            DirCacheEntry preserved = new DirCacheEntry(path);
                            preserved.setFileMode(treeWalk.getFileMode(0));
                            preserved.setObjectId(treeWalk.getObjectId(0));
                            builder.add(preserved);
                        }
                    }
                }
            }

            try (ObjectInserter inserter = repository.newObjectInserter()) {
                for (Map.Entry<String, String> entry : filesToAppend.entrySet()) {
                    byte[] prev = existingBlobs.getOrDefault(entry.getKey(), new byte[0]);
                    byte[] added = entry.getValue().getBytes(StandardCharsets.UTF_8);
                    byte[] combined = new byte[prev.length + added.length];
                    System.arraycopy(prev, 0, combined, 0, prev.length);
                    System.arraycopy(added, 0, combined, prev.length, added.length);

                    ObjectId blobId = inserter.insert(Constants.OBJ_BLOB, combined);
                    DirCacheEntry cacheEntry = new DirCacheEntry(entry.getKey());
                    cacheEntry.setFileMode(FileMode.REGULAR_FILE);
                    cacheEntry.setObjectId(blobId);
                    builder.add(cacheEntry);
                }
                builder.finish();
                ObjectId treeId = inCore.writeTree(inserter);

                PersonIdent ident = new PersonIdent(authorName, authorEmail);
                CommitBuilder commitBuilder = new CommitBuilder();
                commitBuilder.setTreeId(treeId);
                if (parentId != null) {
                    commitBuilder.setParentId(parentId);
                }
                commitBuilder.setAuthor(ident);
                commitBuilder.setCommitter(ident);
                commitBuilder.setMessage(commitMessage);

                ObjectId commitId = inserter.insert(commitBuilder);
                inserter.flush();

                RefUpdate refUpdate = repository.updateRef(fullRef);
                refUpdate.setNewObjectId(commitId);
                refUpdate.setExpectedOldObjectId(parentId != null ? parentId : ObjectId.zeroId());
                refUpdate.setRefLogIdent(ident);
                refUpdate.setRefLogMessage("commit: " + commitMessage.split("\\R", 2)[0], false);
                verifyRefUpdateResult(refUpdate.update(), fullRef);

                return commitId.getName().substring(0, 8);
            }
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    static void verifyRefUpdateResult(RefUpdate.Result result, String fullRef) throws IOException {
        if (result != RefUpdate.Result.NEW && result != RefUpdate.Result.FAST_FORWARD) {
            throw new IOException("Atomic RefUpdate failed for " + fullRef + ": " + result);
        }
    }

    public List<String> listBranches(Git git) throws IOException {
        rwLock.readLock().lock();
        try {
            List<Ref> refs = git.getRepository().getRefDatabase().getRefsByPrefix(Constants.R_HEADS);
            List<String> branches = new ArrayList<>();
            for (Ref ref : refs) {
                branches.add(ref.getName().substring(Constants.R_HEADS.length()));
            }
            Collections.sort(branches);
            return branches;
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public String readFileFromBranch(Git git, String rawBranch, String relativePath) throws IOException {
        String branch = normalizeBranchName(rawBranch);
        rwLock.readLock().lock();
        try {
            Repository repository = git.getRepository();
            Ref ref = repository.exactRef(Constants.R_HEADS + branch);
            if (ref == null) {
                return "";
            }
            try (RevWalk revWalk = new RevWalk(repository)) {
                RevCommit commit = revWalk.parseCommit(ref.getObjectId());
                return readBlobAtCommit(repository, commit, relativePath);
            }
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public String readFileAcrossBranches(Git git, String relativePath) throws IOException {
        rwLock.readLock().lock();
        try {
            StringBuilder combined = new StringBuilder();
            for (String branch : listBranches(git)) {
                String content = readFileFromBranch(git, branch, relativePath);
                if (!content.isEmpty()) {
                    combined.append(content);
                }
            }
            return combined.toString();
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public List<BranchCommit> readBranchCommits(
            Git git,
            String relativePath,
            List<String> allowedBranches
    ) throws IOException {
        rwLock.readLock().lock();
        try {
            Repository repository = git.getRepository();
            Set<String> targetBranches = new LinkedHashSet<>();
            if (allowedBranches != null && !allowedBranches.isEmpty()) {
                for (String raw : allowedBranches) {
                    targetBranches.add(normalizeBranchName(raw));
                }
            } else {
                targetBranches.addAll(listBranches(git));
            }

            List<BranchCommit> results = new ArrayList<>();
            for (String branch : targetBranches) {
                Ref ref = repository.exactRef(Constants.R_HEADS + branch);
                if (ref == null) {
                    continue;
                }
                try (RevWalk revWalk = new RevWalk(repository)) {
                    revWalk.markStart(revWalk.parseCommit(ref.getObjectId()));
                    revWalk.setTreeFilter(AndTreeFilter.create(PathFilter.create(relativePath), TreeFilter.ANY_DIFF));
                    for (RevCommit commit : revWalk) {
                        String snapshot = readBlobAtCommit(repository, commit, relativePath);
                        results.add(new BranchCommit(branch, commit, snapshot));
                    }
                }
            }
            results.sort(Comparator.comparingInt((BranchCommit bc) -> bc.commit().getCommitTime()).reversed());
            return results;
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public static String readBlobAtCommit(Repository repository, RevCommit commit, String relativePath) throws IOException {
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

    public void close(Git git) {
        rwLock.writeLock().lock();
        try {
            if (git != null) {
                git.close();
            }
        } finally {
            rwLock.writeLock().unlock();
        }
    }
}
