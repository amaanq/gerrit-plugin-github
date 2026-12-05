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

import static com.google.common.truth.Truth.assertThat;

import com.googlesource.gerrit.plugins.github.BotMessages;
import org.junit.Test;

public class ImportedBodiesTest {
  private static final int LIMIT = 4 << 10;

  private final ImportedBodies importedBodies = new ImportedBodies(LIMIT);

  @Test
  public void shortBodyIsKept() {
    assertThat(importedBodies.of("Looks good.")).isEqualTo("Looks good.");
  }

  @Test
  public void missingBodyIsKept() {
    assertThat(importedBodies.of(null)).isNull();
  }

  @Test
  public void longBodyIsCutShortAtTheEndOfALine() {
    String body = "A line of a long review.\n".repeat(400);

    String text = importedBodies.of(body);

    assertThat(text.length()).isLessThan(LIMIT);
    assertThat(text).endsWith("A line of a long review.\n\n" + BotMessages.GITHUB_CUT_SHORT);
    assertThat(body).startsWith(text.substring(0, text.indexOf("\n\n")));
  }

  @Test
  public void longLineIsCutShortBetweenCharacters() {
    String body = "✓🐇".repeat(LIMIT);

    String text = importedBodies.of(body);

    assertThat(text.length()).isLessThan(LIMIT);
    assertThat(Character.isHighSurrogate(text.charAt(text.indexOf("\n\n") - 1))).isFalse();
  }

  @Test
  public void bodiesAreNotCutShortWithoutALimit() {
    String body = "x".repeat(LIMIT * 4);

    assertThat(new ImportedBodies(0).of(body)).isEqualTo(body);
  }

  @Test
  public void editOfBodyCutShortIsFound() {
    String oldBody = "Old line.\n".repeat(LIMIT);
    String newBody = "New line.\n".repeat(LIMIT);
    String text = "Patch Set 1:\n\n" + importedBodies.of(oldBody);

    assertThat(
            GitHubCommentEditor.replaceBody(
                text, importedBodies.of(oldBody), importedBodies.of(newBody)))
        .hasValue(
            "Patch Set 1:\n\n" + importedBodies.of(newBody) + "\n\n" + BotMessages.GITHUB_EDITED);
  }
}
