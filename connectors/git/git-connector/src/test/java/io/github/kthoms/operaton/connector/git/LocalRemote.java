/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.treewalk.TreeWalk;

/**
 * A local bare repository as the remote of a test, seeded with three commits on {@code main}
 * ({@code README.md}, then {@code deploy/values.yaml}, then a change of the values), and helpers that
 * look at what a push left in it.
 */
public final class LocalRemote {

    public static final String VALUES_V1 = "image:\n  tag: 1.0.0\n";
    public static final String VALUES_V2 = "image:\n  tag: 1.1.0\n";

    private final Path bare;

    private LocalRemote(Path bare) {
        this.bare = bare;
    }

    /** Creates a bare repository with the three seed commits in {@code directory}. */
    public static LocalRemote create(Path directory) {
        try {
            Path bare = directory.resolve("remote.git");
            try (Git ignored = Git.init()
                    .setBare(true)
                    .setDirectory(bare.toFile())
                    .setInitialBranch("main")
                    .call()) {
                // created empty; the seed commits are pushed below
            }
            Path seed = directory.resolve("seed");
            try (Git git = Git.init()
                    .setDirectory(seed.toFile())
                    .setInitialBranch("main")
                    .call()) {
                PersonIdent seeder = new PersonIdent("Seeder", "seeder@example.com");
                write(seed, "README.md", "# Deployment\n");
                commit(git, "Add the readme", seeder);
                write(seed, "deploy/values.yaml", VALUES_V1);
                commit(git, "Add the deployment values", seeder);
                write(seed, "deploy/values.yaml", VALUES_V2);
                commit(git, "Release 1.1.0", seeder);
                git.push().setRemote(bare.toUri().toString()).add("main").call();
            }
            return new LocalRemote(bare);
        } catch (GitAPIException | IOException e) {
            throw new IllegalStateException("the local remote could not be created", e);
        }
    }

    /** Tags a commit that is on no branch (an empty tree, no parent): a tag name that is taken by an unrelated commit. */
    public void tagUnrelatedCommit(String tagName) {
        try (Git git = Git.open(bare.toFile());
                var inserter = git.getRepository().newObjectInserter();
                RevWalk walk = new RevWalk(git.getRepository())) {
            var builder = new org.eclipse.jgit.lib.CommitBuilder();
            builder.setTreeId(inserter.insert(new org.eclipse.jgit.lib.TreeFormatter()));
            PersonIdent who = new PersonIdent("Other", "other@example.com");
            builder.setAuthor(who);
            builder.setCommitter(who);
            builder.setMessage("Unrelated");
            var id = inserter.insert(builder);
            inserter.flush();
            git.tag()
                    .setName(tagName)
                    .setObjectId(walk.parseAny(id))
                    .setAnnotated(false)
                    .call();
        } catch (GitAPIException | IOException e) {
            throw new IllegalStateException("tagging in the local remote failed", e);
        }
    }

    /** A handle on an existing bare repository, for example one created by {@link #create(Path)}. */
    public static LocalRemote at(Path bare) {
        return new LocalRemote(bare);
    }

    public Path path() {
        return bare;
    }

    /** The URL a repository configuration uses (needs {@code allowLocalRemote}). */
    public String url() {
        return bare.toUri().toString().replaceAll("/$", "");
    }

    /** Commits a file straight into the bare repository's {@code main}, as another user would. */
    public String commitOnMain(String path, String content, String message) {
        try {
            Path clone = Files.createTempDirectory("local-remote-clone");
            try (Git git = Git.cloneRepository()
                    .setURI(url())
                    .setDirectory(clone.toFile())
                    .setBranch("main")
                    .call()) {
                write(clone, path, content);
                String id = commit(git, message, new PersonIdent("Other", "other@example.com"));
                git.push().setRemote("origin").add("main").call();
                return id;
            }
        } catch (GitAPIException | IOException e) {
            throw new IllegalStateException("committing into the local remote failed", e);
        }
    }

    /** The commit id of a branch in the bare repository, or {@code null}. */
    /** The number of commits reachable from {@code branch}. */
    public int commitCount(String branch) {
        try (Git git = Git.open(bare.toFile())) {
            int count = 0;
            for (var ignored : git.log()
                    .add(git.getRepository().resolve("refs/heads/" + branch))
                    .call()) {
                count++;
            }
            return count;
        } catch (IOException | GitAPIException e) {
            throw new IllegalStateException("the commits of the local remote cannot be read", e);
        }
    }

    public String head(String branch) {
        try (Git git = Git.open(bare.toFile())) {
            var id = git.getRepository().resolve("refs/heads/" + branch);
            return id == null ? null : id.getName();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Whether the bare repository has the tag. */
    public boolean hasTag(String name) {
        try (Git git = Git.open(bare.toFile())) {
            return git.getRepository().findRef("refs/tags/" + name) != null;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The content of a file on a branch of the bare repository, or {@code null}. */
    public String file(String branch, String path) {
        try (Git git = Git.open(bare.toFile());
                RevWalk walk = new RevWalk(git.getRepository())) {
            Repository repo = git.getRepository();
            RevCommit commit = walk.parseCommit(repo.resolve("refs/heads/" + branch));
            try (TreeWalk tree = TreeWalk.forPath(repo, path, commit.getTree())) {
                return tree == null
                        ? null
                        : new String(repo.open(tree.getObjectId(0)).getBytes(), StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The message of the newest commit of a branch. */
    public String lastMessage(String branch) {
        try (Git git = Git.open(bare.toFile());
                RevWalk walk = new RevWalk(git.getRepository())) {
            return walk.parseCommit(git.getRepository().resolve("refs/heads/" + branch))
                    .getFullMessage();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The author of the newest commit of a branch, as {@code name <email>}. */
    public String lastAuthor(String branch) {
        try (Git git = Git.open(bare.toFile());
                RevWalk walk = new RevWalk(git.getRepository())) {
            PersonIdent author = walk.parseCommit(git.getRepository().resolve("refs/heads/" + branch))
                    .getAuthorIdent();
            return author.getName() + " <" + author.getEmailAddress() + ">";
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static void write(Path root, String path, String content) throws IOException {
        Path file = root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private static String commit(Git git, String message, PersonIdent who) throws GitAPIException {
        git.add().addFilepattern(".").call();
        return git.commit()
                .setMessage(message)
                .setAuthor(who)
                .setCommitter(who)
                .setSign(false)
                .call()
                .getName();
    }
}
