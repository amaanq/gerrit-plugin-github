// Copyright (C) 2026 The Android Open Source Project
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
// http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.googlesource.gerrit.plugins.github.comments;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.google.common.util.concurrent.Striped;
import com.google.gerrit.entities.Change;
import com.google.gerrit.entities.Project;
import com.google.gerrit.server.GerritPersonIdent;
import com.google.gerrit.server.git.GitRepositoryManager;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.inject.Inject;
import com.google.inject.Provider;
import com.google.inject.Singleton;
import java.io.IOException;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.locks.Lock;
import java.util.function.Consumer;
import org.eclipse.jgit.lib.CommitBuilder;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectInserter;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.lib.RefUpdate;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.lib.TreeFormatter;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.treewalk.TreeWalk;

/**
 * Stores the {@link ChangeCommentLinks} of the changes of a project in the project itself, as one
 * JSON file for each change, named after its number, on a ref that is not replicated to GitHub.
 */
@Singleton
public class CommentLinks {
  static final String REF = "refs/github/comments";

  private static final int MAX_ATTEMPTS = 3;

  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
  private static final Striped<Lock> updates = Striped.lock(16);

  private final GitRepositoryManager repoManager;
  private final Provider<PersonIdent> serverIdent;

  @Inject
  CommentLinks(
      GitRepositoryManager repoManager, @GerritPersonIdent Provider<PersonIdent> serverIdent) {
    this.repoManager = repoManager;
    this.serverIdent = serverIdent;
  }

  /** Returns the links of the comments of a change, which are empty if there are none yet. */
  public ChangeCommentLinks read(Project.NameKey project, Change.Id change) throws IOException {
    try (Repository repo = repoManager.openRepository(project)) {
      Ref ref = repo.exactRef(REF);
      return ref == null ? new ChangeCommentLinks() : read(repo, ref.getObjectId(), change);
    }
  }

  /**
   * Updates the links of the comments of a change.
   *
   * @return the updated links.
   */
  public ChangeCommentLinks update(
      Project.NameKey project, Change.Id change, Consumer<ChangeCommentLinks> update)
      throws IOException {
    Lock lock = updates.get(project);
    lock.lock();
    try (Repository repo = repoManager.openRepository(project)) {
      for (int attempt = 1; ; attempt++) {
        Ref ref = repo.exactRef(REF);
        ObjectId oldCommit = ref == null ? ObjectId.zeroId() : ref.getObjectId();
        ChangeCommentLinks links =
            ref == null ? new ChangeCommentLinks() : read(repo, oldCommit, change);
        update.accept(links);

        ObjectId newCommit = write(repo, ref == null ? null : oldCommit, change, links);
        RefUpdate refUpdate = repo.updateRef(REF);
        refUpdate.setExpectedOldObjectId(oldCommit);
        refUpdate.setNewObjectId(newCommit);
        refUpdate.disableRefLog();
        RefUpdate.Result result = refUpdate.update();
        switch (result) {
          case NEW, FAST_FORWARD -> {
            return links;
          }
          case LOCK_FAILURE -> {
            if (attempt >= MAX_ATTEMPTS) {
              throw new IOException("Cannot update " + REF + " of " + project + ": " + result);
            }
          }
          default ->
              throw new IOException("Cannot update " + REF + " of " + project + ": " + result);
        }
      }
    } finally {
      lock.unlock();
    }
  }

  private static ChangeCommentLinks read(Repository repo, ObjectId commit, Change.Id change)
      throws IOException {
    try (RevWalk walk = new RevWalk(repo)) {
      RevCommit revCommit = walk.parseCommit(commit);
      try (TreeWalk treeWalk = TreeWalk.forPath(repo, fileName(change), revCommit.getTree())) {
        if (treeWalk == null) {
          return new ChangeCommentLinks();
        }
        String json = new String(repo.open(treeWalk.getObjectId(0)).getBytes(), UTF_8);
        ChangeCommentLinks links = GSON.fromJson(json, ChangeCommentLinks.class);
        links.ensureInitialized();
        return links;
      }
    }
  }

  private ObjectId write(
      Repository repo, ObjectId oldCommit, Change.Id change, ChangeCommentLinks links)
      throws IOException {
    Map<String, ObjectId> files = new TreeMap<>();
    try (ObjectReader reader = repo.newObjectReader();
        RevWalk walk = new RevWalk(reader)) {
      if (oldCommit != null) {
        try (TreeWalk treeWalk = new TreeWalk(reader)) {
          treeWalk.addTree(walk.parseCommit(oldCommit).getTree());
          while (treeWalk.next()) {
            files.put(treeWalk.getPathString(), treeWalk.getObjectId(0));
          }
        }
      }
    }

    try (ObjectInserter inserter = repo.newObjectInserter()) {
      files.put(
          fileName(change),
          inserter.insert(Constants.OBJ_BLOB, GSON.toJson(links).getBytes(UTF_8)));
      TreeFormatter tree = new TreeFormatter();
      for (Map.Entry<String, ObjectId> file : files.entrySet()) {
        tree.append(file.getKey(), FileMode.REGULAR_FILE, file.getValue());
      }

      CommitBuilder commit = new CommitBuilder();
      commit.setTreeId(inserter.insert(tree));
      if (oldCommit != null) {
        commit.setParentId(oldCommit);
      }
      PersonIdent ident = serverIdent.get();
      commit.setAuthor(ident);
      commit.setCommitter(ident);
      commit.setMessage("Update links of comments of change " + change.get() + "\n");
      ObjectId commitId = inserter.insert(commit);
      inserter.flush();
      return commitId;
    }
  }

  private static String fileName(Change.Id change) {
    return Integer.toString(change.get());
  }
}
