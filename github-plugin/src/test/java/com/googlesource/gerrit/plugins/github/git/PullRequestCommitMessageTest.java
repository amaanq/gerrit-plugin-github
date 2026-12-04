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

import static com.google.common.truth.Truth.assertThat;

import com.google.gerrit.entities.Change;
import org.junit.Test;

public class PullRequestCommitMessageTest {
  private static final String URL = "https://github.com/org/repo/pull/1";
  private static final Change.Key CHANGE_KEY =
      Change.key("I0123456789abcdef0123456789abcdef01234567");

  @Test
  public void titleAndDescription() {
    assertThat(PullRequestCommitMessage.format("Title", "Description", URL, CHANGE_KEY))
        .isEqualTo(
            """
            Title

            Description

            GitHub-Pull-Request: https://github.com/org/repo/pull/1
            Change-Id: I0123456789abcdef0123456789abcdef01234567
            """);
  }

  @Test
  public void withoutDescription() {
    String expected =
        """
        Title

        GitHub-Pull-Request: https://github.com/org/repo/pull/1
        Change-Id: I0123456789abcdef0123456789abcdef01234567
        """;
    assertThat(PullRequestCommitMessage.format("Title", null, URL, CHANGE_KEY)).isEqualTo(expected);
    assertThat(PullRequestCommitMessage.format("Title", " \r\n ", URL, CHANGE_KEY))
        .isEqualTo(expected);
  }

  @Test
  public void normalizesDescription() {
    assertThat(
            PullRequestCommitMessage.format(
                " Title ", "\r\nFirst line\r\n\r\nSecond line\r\n", URL, CHANGE_KEY))
        .isEqualTo(
            """
            Title

            First line

            Second line

            GitHub-Pull-Request: https://github.com/org/repo/pull/1
            Change-Id: I0123456789abcdef0123456789abcdef01234567
            """);
  }
}
