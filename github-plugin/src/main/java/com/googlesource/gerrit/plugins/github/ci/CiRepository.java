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

package com.googlesource.gerrit.plugins.github.ci;

import com.google.gerrit.common.Nullable;
import com.google.gerrit.entities.Change;
import com.google.gerrit.entities.PatchSet;
import com.google.gerrit.entities.Project;
import com.google.gerrit.server.git.GitRepositoryManager;
import com.google.gson.JsonElement;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.googlesource.gerrit.plugins.github.GitHubConfig;
import com.googlesource.gerrit.plugins.github.app.GitHubApp;
import com.googlesource.gerrit.plugins.github.app.GitHubAppApi;
import com.googlesource.gerrit.plugins.github.app.GitHubAppApi.GitHubApiException;
import java.io.IOException;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.revwalk.filter.RevFilter;
import org.eclipse.jgit.transport.PushResult;
import org.eclipse.jgit.transport.RefSpec;
import org.eclipse.jgit.transport.RemoteRefUpdate;
import org.eclipse.jgit.treewalk.EmptyTreeIterator;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.eclipse.jgit.treewalk.filter.TreeFilter;

/**
 * The GitHub repository that patch sets are pushed to for GitHub Actions to run on them, each as a
 * branch named review/change/patch-set, deleted once the patch set is voted on or replaced, or its
 * change is closed.
 */
@Singleton
public class CiRepository {
  private static final Pattern PATCH_SET_BRANCH = Pattern.compile("review/(\\d+)/(\\d+)");

  private final GitRepositoryManager repoManager;
  private final GitHubApp gitHubApp;
  private final GitHubAppApi gitHubAppApi;
  private final GitHubConfig config;

  @Inject
  CiRepository(
      GitRepositoryManager repoManager,
      GitHubApp gitHubApp,
      GitHubAppApi gitHubAppApi,
      GitHubConfig config) {
    this.repoManager = repoManager;
    this.gitHubApp = gitHubApp;
    this.gitHubAppApi = gitHubAppApi;
    this.config = config;
  }

  /** Returns the branch that a patch set is pushed to. */
  public static String branchOf(PatchSet.Id patchSet) {
    return "review/" + patchSet.changeId().get() + "/" + patchSet.get();
  }

  /** Returns the patch set that a branch was pushed for, if it is the branch of a patch set. */
  public static Optional<PatchSet.Id> patchSetOf(@Nullable String branch) {
    if (branch == null) {
      return Optional.empty();
    }
    Matcher matcher = PATCH_SET_BRANCH.matcher(branch);
    if (!matcher.matches()) {
      return Optional.empty();
    }
    return Optional.of(
        PatchSet.id(
            Change.id(Integer.parseInt(matcher.group(1))), Integer.parseInt(matcher.group(2))));
  }

  /** Pushes a patch set to its branch, which starts the workflows that run on pushes to it. */
  public void pushPatchSet(Project.NameKey project, CiConfig ci, PatchSet.Id patchSet)
      throws IOException {
    String source = patchSet.toRefName();
    String target = "refs/heads/" + branchOf(patchSet);
    try (Repository repo = repoManager.openRepository(project);
        Git git = new Git(repo)) {
      Iterable<PushResult> results =
          git.push()
              .setRemote(config.gitHubUrl + "/" + ci.repository() + ".git")
              .setRefSpecs(new RefSpec(source + ":" + target).setForceUpdate(true))
              .setCredentialsProvider(gitHubApp.getCredentialsProvider(ci.repository()))
              .call();
      for (PushResult result : results) {
        for (RemoteRefUpdate update : result.getRemoteUpdates()) {
          if (update.getStatus() != RemoteRefUpdate.Status.OK
              && update.getStatus() != RemoteRefUpdate.Status.UP_TO_DATE) {
            throw new IOException(
                "Cannot push "
                    + source
                    + " of "
                    + project
                    + " to "
                    + target
                    + " of "
                    + ci.repository()
                    + ": "
                    + update.getStatus()
                    + (update.getMessage() == null ? "" : " " + update.getMessage()));
          }
        }
      }
    } catch (GitAPIException e) {
      throw new IOException(
          "Cannot push " + source + " of " + project + " to " + ci.repository(), e);
    }
  }

  /** Deletes the branch of a patch set, if it still exists. */
  public void deletePatchSetBranch(CiConfig ci, PatchSet.Id patchSet) throws IOException {
    deleteBranch(ci, branchOf(patchSet));
  }

  /** Deletes the branches of the patch sets of a change before a patch set, or of all of them. */
  public void deleteChangeBranches(CiConfig ci, Change.Id change, int beforePatchSet)
      throws IOException {
    JsonElement refs =
        gitHubAppApi.request(
            ci.repository(),
            "GET",
            "/repos/" + ci.repository() + "/git/matching-refs/heads/review/" + change.get() + "/",
            null);
    for (JsonElement ref : refs.getAsJsonArray()) {
      String branch =
          ref.getAsJsonObject().get("ref").getAsString().substring("refs/heads/".length());
      Optional<PatchSet.Id> patchSet = patchSetOf(branch);
      if (patchSet.isPresent()
          && patchSet.get().changeId().equals(change)
          && patchSet.get().get() < beforePatchSet) {
        deleteBranch(ci, branch);
      }
    }
  }

  /**
   * Returns the paths that the commit of a patch set changes from the commit that it would be
   * merged onto, both sides of renames included, so that the changes of the commits that it is
   * based on count too.
   */
  public Set<String> changedPaths(
      Project.NameKey project, PatchSet.Id patchSet, String targetBranch) throws IOException {
    try (Repository repo = repoManager.openRepository(project);
        RevWalk walk = new RevWalk(repo)) {
      Ref ref = repo.exactRef(patchSet.toRefName());
      if (ref == null) {
        throw new IOException("No " + patchSet.toRefName() + " in " + project);
      }
      RevCommit head = walk.parseCommit(ref.getObjectId());
      Ref target = repo.exactRef(targetBranch);
      RevCommit base = null;
      if (target != null) {
        walk.setRevFilter(RevFilter.MERGE_BASE);
        walk.markStart(head);
        walk.markStart(walk.parseCommit(target.getObjectId()));
        base = walk.next();
        walk.reset();
        walk.setRevFilter(RevFilter.ALL);
      }
      try (TreeWalk treeWalk = new TreeWalk(repo)) {
        treeWalk.setRecursive(true);
        treeWalk.setFilter(TreeFilter.ANY_DIFF);
        if (base == null) {
          treeWalk.addTree(new EmptyTreeIterator());
        } else {
          treeWalk.addTree(walk.parseCommit(base).getTree());
        }
        treeWalk.addTree(head.getTree());
        Set<String> paths = new HashSet<>();
        while (treeWalk.next()) {
          paths.add(treeWalk.getPathString());
        }
        return paths;
      }
    }
  }

  private void deleteBranch(CiConfig ci, String branch) throws IOException {
    try {
      gitHubAppApi.request(
          ci.repository(),
          "DELETE",
          "/repos/" + ci.repository() + "/git/refs/heads/" + branch,
          null);
    } catch (GitHubApiException e) {
      if (e.getStatus() != 404 && e.getStatus() != 422) {
        throw e;
      }
    }
  }
}
