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

import com.google.gerrit.entities.PatchSet;
import com.googlesource.gerrit.plugins.github.app.GitHubAppApi;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import org.eclipse.jgit.diff.RawText;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.treewalk.TreeWalk;

/**
 * Finds the patch sets of a change that the commits of its pull request are imported as.
 *
 * <p>Pull requests are imported as one commit with the tree of their head, so the patch set of a
 * commit of a pull request is the latest one with the same tree.
 */
class ImportedPatchSets implements AutoCloseable {
  private final GitHubAppApi api;
  private final String repository;
  private final Repository repo;
  private final RevWalk walk;
  private final Map<ObjectId, PatchSet> patchSetByTree = new HashMap<>();
  private final Map<String, Optional<PatchSet>> patchSetByGitHubCommit = new HashMap<>();

  /**
   * @param repository the repository of the pull request, as owner/name.
   * @param patchSets the patch sets of the change, from the oldest to the latest.
   */
  ImportedPatchSets(
      GitHubAppApi api, String repository, Repository repo, Iterable<PatchSet> patchSets)
      throws IOException {
    this.api = api;
    this.repository = repository;
    this.repo = repo;
    this.walk = new RevWalk(repo);
    for (PatchSet patchSet : patchSets) {
      patchSetByTree.put(walk.parseCommit(patchSet.commitId()).getTree().getId(), patchSet);
    }
  }

  /** Returns the patch set that a commit of the pull request is imported as, if any. */
  Optional<PatchSet> of(String gitHubCommit) throws IOException {
    Optional<PatchSet> patchSet = patchSetByGitHubCommit.get(gitHubCommit);
    if (patchSet == null) {
      String tree =
          api.request(
                  repository, "GET", "/repos/" + repository + "/git/commits/" + gitHubCommit, null)
              .getAsJsonObject()
              .getAsJsonObject("tree")
              .get("sha")
              .getAsString();
      patchSet = Optional.ofNullable(patchSetByTree.get(ObjectId.fromString(tree)));
      patchSetByGitHubCommit.put(gitHubCommit, patchSet);
    }
    return patchSet;
  }

  /**
   * Returns the length of a line of a file of a patch set, or of its parent.
   *
   * @param line the number of the line, starting at 1.
   */
  OptionalInt lineLength(PatchSet patchSet, boolean parent, String path, int line)
      throws IOException {
    RevCommit commit = walk.parseCommit(patchSet.commitId());
    if (parent) {
      if (commit.getParentCount() == 0) {
        return OptionalInt.empty();
      }
      commit = walk.parseCommit(commit.getParent(0));
    }
    try (TreeWalk treeWalk = TreeWalk.forPath(repo, path, commit.getTree())) {
      if (treeWalk == null) {
        return OptionalInt.empty();
      }
      RawText text = new RawText(repo.open(treeWalk.getObjectId(0)).getCachedBytes());
      return line >= 1 && line <= text.size()
          ? OptionalInt.of(text.getString(line - 1).length())
          : OptionalInt.empty();
    }
  }

  @Override
  public void close() {
    walk.close();
  }
}
