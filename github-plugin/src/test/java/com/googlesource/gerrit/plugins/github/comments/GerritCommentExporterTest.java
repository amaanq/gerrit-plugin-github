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

public class GerritCommentExporterTest {
  @Test
  public void textOfMessageLeavesOutItsHeaderAndCommentCount() {
    assertThat(GerritCommentExporter.textOf("Patch Set 2:\n\n(3 comments)\n\nLooks good."))
        .isEqualTo("Looks good.");
  }

  @Test
  public void textOfMessageKeepsVotes() {
    assertThat(GerritCommentExporter.textOf("Patch Set 1: Code-Review+2 Verified+1\n\nShip it."))
        .isEqualTo("**Code-Review+2 Verified+1**\n\nShip it.");
  }

  @Test
  public void textOfMessageWithOnlyCommentsIsEmpty() {
    assertThat(GerritCommentExporter.textOf("Patch Set 1:\n\n(1 comment)")).isEmpty();
  }

  @Test
  public void textOfMessageKeepsItsParagraphs() {
    assertThat(GerritCommentExporter.textOf("Patch Set 1:\n\nFirst.\n\nSecond."))
        .isEqualTo("First.\n\nSecond.");
  }
}
