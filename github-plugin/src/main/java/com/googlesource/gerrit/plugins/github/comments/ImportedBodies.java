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

import com.google.common.annotations.VisibleForTesting;
import com.google.gerrit.common.Nullable;
import com.google.gerrit.server.config.GerritServerConfig;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.googlesource.gerrit.plugins.github.BotMessages;
import org.eclipse.jgit.lib.Config;

/**
 * The text that the bodies of comments made on GitHub are imported as on Gerrit.
 *
 * <p>Gerrit rejects comments and messages longer than change.commentSizeLimit, which the comments
 * of bots on GitHub often are. Bodies that are too long are cut short, leaving room for the text
 * they are imported in, such as the mention of their author.
 *
 * <p>Edits of comments look for the old body as it was imported, so this has to give the same text
 * for the same body.
 */
@Singleton
public class ImportedBodies {
  /** The room left for the text that bodies are imported in. */
  private static final int ROOM = 1 << 10;

  private static final String NOTE = "\n\n" + BotMessages.GITHUB_CUT_SHORT;

  private final int maxLength;

  @Inject
  ImportedBodies(@GerritServerConfig Config config) {
    this(config.getInt("change", "commentSizeLimit", 16 << 10));
  }

  @VisibleForTesting
  ImportedBodies(int commentSizeLimit) {
    maxLength =
        commentSizeLimit > 0
            ? Math.max(commentSizeLimit - ROOM, commentSizeLimit / 2)
            : Integer.MAX_VALUE;
  }

  /**
   * Returns the text that the body of a comment is imported as: the body, cut short at the end of a
   * line if it is too long.
   */
  @Nullable
  public String of(@Nullable String body) {
    if (body == null || body.length() <= maxLength) {
      return body;
    }
    int end = Math.max(0, maxLength - NOTE.length());
    int lineEnd = body.lastIndexOf('\n', end);
    if (lineEnd > 0) {
      end = lineEnd;
    } else if (end > 0 && Character.isHighSurrogate(body.charAt(end - 1))) {
      end--;
    }
    return body.substring(0, end).stripTrailing() + NOTE;
  }
}
