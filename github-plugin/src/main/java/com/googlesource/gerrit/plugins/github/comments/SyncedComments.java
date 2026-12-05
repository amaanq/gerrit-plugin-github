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

import com.google.common.base.Strings;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Conventions of the comments synchronized between Gerrit and GitHub. */
public final class SyncedComments {
  /** The tag of the reviews posted on changes for comments made on GitHub. */
  public static final String GERRIT_TAG = "github";

  /**
   * The start of the HTML comment hidden in the comments posted on GitHub for comments made on
   * Gerrit, which tells them apart from comments made on GitHub.
   */
  static final String GITHUB_MARKER = "<!-- gerrit:";

  private static final Pattern GITHUB_MARKER_PATTERN =
      Pattern.compile(Pattern.quote(GITHUB_MARKER) + "(\\S+) -->");

  private SyncedComments() {}

  /** Returns whether a comment on GitHub was posted for a comment made on Gerrit. */
  public static boolean isFromGerrit(String gitHubBody) {
    return gitHubBody != null && gitHubBody.contains(GITHUB_MARKER);
  }

  /** Returns the ID of the comment made on Gerrit that a comment on GitHub was posted for. */
  static Optional<String> gerritIdOf(String gitHubBody) {
    Matcher marker = GITHUB_MARKER_PATTERN.matcher(Strings.nullToEmpty(gitHubBody));
    return marker.find() ? Optional.of(marker.group(1)) : Optional.empty();
  }

  /** Returns the body of a comment on GitHub, marked as posted for a comment made on Gerrit. */
  static String markFromGerrit(String body, String gerritId) {
    return body + "\n\n" + GITHUB_MARKER + gerritId + " -->";
  }
}
