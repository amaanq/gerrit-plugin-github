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

package com.googlesource.gerrit.plugins.github.git;

import com.google.gerrit.entities.Change;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectInserter;
import org.kohsuke.github.GHPullRequest;

/**
 * Derives the Change-Id of a pull request from its GitHub ID, which is stable across pushes to the
 * pull request and renames of the repository, so that every import of the pull request ends up in
 * the same change.
 */
final class PullRequestChangeKey {
  private PullRequestChangeKey() {}

  static Change.Key of(GHPullRequest pr) {
    try (ObjectInserter.Formatter formatter = new ObjectInserter.Formatter()) {
      return Change.key(
          "I"
              + formatter
                  .idFor(Constants.OBJ_BLOB, Constants.encode("GitHub pull request " + pr.getId()))
                  .name());
    }
  }
}
