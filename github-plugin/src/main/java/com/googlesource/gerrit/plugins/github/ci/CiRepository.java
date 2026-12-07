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
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.googlesource.gerrit.plugins.github.app.GitHubAppApi;
import com.googlesource.gerrit.plugins.github.app.GitHubAppApi.GitHubApiException;
import java.io.IOException;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The CI repository: the GitHub repository on which CI actions are run by pushing changes.
 * Each patch set is pushed as a branch named review/change/patch-set, which is
 * deleted once the patch set is voted on.
 */
@Singleton
public class CiRepository {
  private static final Pattern PATCH_SET_BRANCH = Pattern.compile("review/(\\d+)/(\\d+)");

  private final GitHubAppApi gitHubAppApi;

  @Inject
  CiRepository(GitHubAppApi gitHubAppApi) {
    this.gitHubAppApi = gitHubAppApi;
  }

  /** Returns the branch name for a patch set. */
  public static String branchOf(PatchSet.Id patchSet) {
    return "review/" + patchSet.changeId().get() + "/" + patchSet.get();
  }

  /** Returns the patch set that a branch was pushed for, if there is one. */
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

  /** Deletes the branch for a patch set, if it still exists. */
  public void deletePatchSetBranch(CiConfig ci, PatchSet.Id patchSet) throws IOException {
    deleteBranch(ci, branchOf(patchSet));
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
