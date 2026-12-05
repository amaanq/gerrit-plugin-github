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

import org.junit.Test;

public class DiffHunksTest {
  private static final String PATCH =
      String.join(
          "\n",
          "@@ -1,4 +1,4 @@",
          " one",
          "-two",
          "+2",
          " three",
          " four",
          "@@ -10,3 +10,4 @@ some context",
          " ten",
          "+ten and a half",
          " eleven",
          " twelve");

  private final DiffHunks hunks = DiffHunks.parse(PATCH);

  @Test
  public void linesOfHunksAreOnTheirSide() {
    assertThat(hunks.contains(false, 1, 4)).isTrue();
    assertThat(hunks.contains(true, 1, 4)).isTrue();
    assertThat(hunks.contains(false, 10, 13)).isTrue();
    assertThat(hunks.contains(true, 10, 12)).isTrue();
  }

  @Test
  public void linesAddedToTheRightSideAreNotOnTheLeftSide() {
    assertThat(hunks.contains(false, 13, 13)).isTrue();
    assertThat(hunks.contains(true, 13, 13)).isFalse();
  }

  @Test
  public void linesBetweenHunksAreNotInTheDiff() {
    assertThat(hunks.contains(false, 5, 5)).isFalse();
    assertThat(hunks.contains(true, 9, 9)).isFalse();
  }

  @Test
  public void linesAcrossHunksAreNotInTheDiff() {
    assertThat(hunks.contains(false, 4, 10)).isFalse();
  }

  @Test
  public void addedFileOnlyHasTheRightSide() {
    DiffHunks added = DiffHunks.parse("@@ -0,0 +1,2 @@\n+one\n+two");

    assertThat(added.contains(false, 1, 2)).isTrue();
    assertThat(added.contains(true, 1, 1)).isFalse();
  }
}
