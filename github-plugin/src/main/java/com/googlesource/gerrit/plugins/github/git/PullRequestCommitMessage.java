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

import com.google.common.base.Strings;
import com.google.gerrit.common.Nullable;
import com.google.gerrit.entities.Change;

/** Formats the message of the squashed commit of a pull request. */
final class PullRequestCommitMessage {
  private PullRequestCommitMessage() {}

  static String format(
      String title, @Nullable String description, String url, Change.Key changeKey) {
    StringBuilder message = new StringBuilder(title.strip()).append("\n\n");
    String body = normalize(Strings.nullToEmpty(description));
    if (!body.isEmpty()) {
      message.append(body).append("\n\n");
    }
    return message
        .append("GitHub-Pull-Request: ")
        .append(url)
        .append("\n")
        .append("Change-Id: ")
        .append(changeKey)
        .append("\n")
        .toString();
  }

  private static String normalize(String text) {
    return text.replace("\r\n", "\n").strip();
  }
}
