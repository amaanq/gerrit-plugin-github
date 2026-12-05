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
import java.util.List;
import org.eclipse.jgit.lib.PersonIdent;
import org.junit.Test;

public class PullRequestCommitMessageTest {
  private static final String URL = "https://github.com/org/repo/pull/1";
  private static final Change.Key CHANGE_KEY =
      Change.key("I0123456789abcdef0123456789abcdef01234567");
  private static final PersonIdent AUTHOR = new PersonIdent("Author", "author@example.com");
  private static final PersonIdent OTHER = new PersonIdent("Other", "other@example.com");

  @Test
  public void titleAndDescription() {
    assertThat(format("Title", "Description"))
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
    assertThat(format("Title", null)).isEqualTo(expected);
    assertThat(format("Title", " \r\n ")).isEqualTo(expected);
  }

  @Test
  public void normalizesDescription() {
    assertThat(format(" Title ", "\r\nFirst line\r\n\r\nSecond line\r\n"))
        .isEqualTo(
            """
            Title

            First line

            Second line

            GitHub-Pull-Request: https://github.com/org/repo/pull/1
            Change-Id: I0123456789abcdef0123456789abcdef01234567
            """);
  }

  @Test
  public void removesHtmlComments() {
    assertThat(
            format(
                "Title",
                """
                <!-- Describe your change. -->
                Description

                <!--
                  Link the issues fixed by your change.
                -->

                Fixes #1 <!-- inline -->
                """))
        .isEqualTo(
            """
            Title

            Description

            Fixes #1

            GitHub-Pull-Request: https://github.com/org/repo/pull/1
            Change-Id: I0123456789abcdef0123456789abcdef01234567
            """);
    assertThat(format("Title", "<!-- Describe your change. -->")).isEqualTo(format("Title", null));
  }

  @Test
  public void removesGhStackFooter() {
    String footer =
        "<sub>Stack created with <a href=\"https://github.com/github/gh-stack\">GitHub Stacks"
            + " CLI</a> • <a href=\"https://gh.io/stacks-feedback\">Give Feedback 💬</a></sub>";
    assertThat(format("Title", footer)).isEqualTo(format("Title", null));
    assertThat(format("Title", "Description\r\n\r\n" + footer))
        .isEqualTo(format("Title", "Description"));
  }

  @Test
  public void listsCommits() {
    assertThat(
            format(
                "Title",
                "Description",
                commit(AUTHOR, "First commit"),
                commit(AUTHOR, "Second commit\n\nFirst paragraph\nwrapped\n\nSecond paragraph")))
        .isEqualTo(
            """
            Title

            Description

            * First commit

            * Second commit

              First paragraph
              wrapped

              Second paragraph

            GitHub-Pull-Request: https://github.com/org/repo/pull/1
            Change-Id: I0123456789abcdef0123456789abcdef01234567
            """);
  }

  @Test
  public void omitsOnlyCommitWithTheMessageOfThePullRequest() {
    assertThat(format("Title", "Description", commit(AUTHOR, "Title\n\nDescription\n")))
        .isEqualTo(format("Title", "Description"));
    assertThat(format("Title", null, commit(AUTHOR, "Title"))).isEqualTo(format("Title", null));
  }

  @Test
  public void gathersTrailers() {
    assertThat(
            format(
                "Title",
                null,
                commit(
                    AUTHOR,
                    """
                    First commit

                    Bug: 42
                    Signed-off-by: Author <author@example.com>
                    Change-Id: I1111111111111111111111111111111111111111
                    """),
                commit(
                    AUTHOR,
                    """
                    Second commit

                    signed-off-by: Author <author@example.com>
                    Co-authored-by: Other <other@example.com>
                    Change-Id: I2222222222222222222222222222222222222222
                    """)))
        .isEqualTo(
            """
            Title

            * First commit

              Bug: 42

            * Second commit

            Signed-off-by: Author <author@example.com>
            Co-authored-by: Other <other@example.com>
            GitHub-Pull-Request: https://github.com/org/repo/pull/1
            Change-Id: I0123456789abcdef0123456789abcdef01234567
            """);
  }

  @Test
  public void gathersTrailersMixedWithTheTextOfTheLastParagraph() {
    assertThat(
            format(
                "Title",
                null,
                commit(
                    AUTHOR,
                    """
                    First commit

                    Fixes the thing.
                    Signed-off-by: Author <author@example.com>
                    """),
                commit(OTHER, "Second commit")))
        .isEqualTo(
            """
            Title

            * First commit

              Fixes the thing.

            * Second commit

            Signed-off-by: Author <author@example.com>
            Co-authored-by: Other <other@example.com>
            GitHub-Pull-Request: https://github.com/org/repo/pull/1
            Change-Id: I0123456789abcdef0123456789abcdef01234567
            """);
  }

  @Test
  public void gathersTrailersAfterTextThatIsNotAscii() {
    assertThat(
            format(
                "Title",
                null,
                commit(
                    AUTHOR,
                    """
                    Fïrst cömmit ✓

                    Bödy.

                    Bug: 42
                    Signed-off-by: Äuthor <author@example.com>
                    """),
                commit(OTHER, "Second commit")))
        .isEqualTo(
            """
            Title

            * Fïrst cömmit ✓

              Bödy.

              Bug: 42

            * Second commit

            Signed-off-by: Äuthor <author@example.com>
            Co-authored-by: Other <other@example.com>
            GitHub-Pull-Request: https://github.com/org/repo/pull/1
            Change-Id: I0123456789abcdef0123456789abcdef01234567
            """);
  }

  @Test
  public void creditsOtherAuthors() {
    assertThat(
            format(
                "Title",
                null,
                commit(OTHER, "First commit\n\nCo-authored-by: Author <AUTHOR@example.com>"),
                commit(new PersonIdent("Author", "author@users.noreply.github.com"), "Second"),
                commit(OTHER, "Third commit")))
        .isEqualTo(
            """
            Title

            * First commit

            * Second

            * Third commit

            Co-authored-by: Other <other@example.com>
            GitHub-Pull-Request: https://github.com/org/repo/pull/1
            Change-Id: I0123456789abcdef0123456789abcdef01234567
            """);
  }

  @Test
  public void keepsSubjectThatLooksLikeATrailer() {
    assertThat(format("Title", null, commit(AUTHOR, "Fix: something"), commit(AUTHOR, "Other")))
        .isEqualTo(
            """
            Title

            * Fix: something

            * Other

            GitHub-Pull-Request: https://github.com/org/repo/pull/1
            Change-Id: I0123456789abcdef0123456789abcdef01234567
            """);
  }

  private static String format(
      String title, String description, PullRequestCommitMessage.Commit... commits) {
    return PullRequestCommitMessage.format(
        title, description, AUTHOR, List.of(commits), URL, CHANGE_KEY);
  }

  private static PullRequestCommitMessage.Commit commit(PersonIdent author, String message) {
    return new PullRequestCommitMessage.Commit(author, message);
  }
}
