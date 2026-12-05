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
import static com.googlesource.gerrit.plugins.github.comments.GitHubCommentEditor.replaceBody;

import org.junit.Test;

public class GitHubCommentEditorTest {
  private static final String MESSAGE = "Patch Set 2: Code-Review+2\n\n(1 comment)\n\nLooks good.";

  @Test
  public void editReplacesTheBodyAndNotesTheEdit() {
    assertThat(replaceBody(MESSAGE, "Looks good.", "Looks great."))
        .hasValue(
            "Patch Set 2: Code-Review+2\n\n(1 comment)\n\nLooks great.\n\n*(edited on GitHub)*");
  }

  @Test
  public void editOfEditedBodyNotesTheEditOnce() {
    String edited = replaceBody(MESSAGE, "Looks good.", "Looks great.").get();

    assertThat(replaceBody(edited, "Looks great.", "Looks perfect."))
        .hasValue(
            "Patch Set 2: Code-Review+2\n\n(1 comment)\n\nLooks perfect.\n\n*(edited on GitHub)*");
  }

  @Test
  public void deletionReplacesTheBody() {
    String edited = replaceBody(MESSAGE, "Looks good.", "Looks great.").get();

    assertThat(replaceBody(edited, "Looks great.", null))
        .hasValue("Patch Set 2: Code-Review+2\n\n(1 comment)\n\n*(deleted on GitHub)*");
  }

  @Test
  public void bodyIsOnlyReplacedAsWholeLines() {
    assertThat(replaceBody("Patch Set 1:\n\nNo, it is fine.\n\nfine.", "fine.", "OK."))
        .hasValue("Patch Set 1:\n\nNo, it is fine.\n\nOK.\n\n*(edited on GitHub)*");
  }

  @Test
  public void bodyKeepsTheTextAroundIt() {
    assertThat(
            replaceBody("@octocat commented on GitHub:\n\nHi\n\nOn a.txt:\n\nThere", "Hi", "Hey"))
        .hasValue(
            "@octocat commented on GitHub:\n\nHey\n\n*(edited on GitHub)*\n\nOn a.txt:\n\nThere");
  }

  @Test
  public void missingOrEmptyBodyIsNotReplaced() {
    assertThat(replaceBody(MESSAGE, "Something else.", "New")).isEmpty();
    assertThat(replaceBody(MESSAGE, "", "New")).isEmpty();
  }
}
