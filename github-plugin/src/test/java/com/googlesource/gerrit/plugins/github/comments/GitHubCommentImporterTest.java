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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.Test;
import org.kohsuke.github.GHPullRequestReviewComment;

public class GitHubCommentImporterTest {
  private static final String DIFF_HUNK =
      "@@ -1,3 +1,4 @@\n line one\n-line two\n+line 2\n+line 2.5\n line three";

  @Test
  public void quoteOfSingleLineIsTheLastLineOfTheDiffHunk() {
    GHPullRequestReviewComment comment = comment(4, -1, DIFF_HUNK);

    assertThat(GitHubCommentImporter.quote(comment)).isEqualTo("Line 4:\n> line three\n\n");
  }

  @Test
  public void quoteOfLinesIsTheEndOfTheDiffHunk() {
    GHPullRequestReviewComment comment = comment(4, 2, DIFF_HUNK);

    assertThat(GitHubCommentImporter.quote(comment))
        .isEqualTo("Lines 2-4:\n> line 2\n> line 2.5\n> line three\n\n");
  }

  @Test
  public void quoteOfOutdatedCommentUsesItsOriginalLines() {
    GHPullRequestReviewComment comment = comment(0, -1, DIFF_HUNK);
    when(comment.getOriginalLine()).thenReturn(4);
    when(comment.getOriginalStartLine()).thenReturn(3);

    assertThat(GitHubCommentImporter.quote(comment))
        .isEqualTo("Lines 3-4:\n> line 2.5\n> line three\n\n");
  }

  @Test
  public void quoteOfFileCommentIsEmpty() {
    GHPullRequestReviewComment comment = comment(0, -1, null);

    assertThat(GitHubCommentImporter.quote(comment)).isEmpty();
  }

  private static GHPullRequestReviewComment comment(int line, int startLine, String diffHunk) {
    GHPullRequestReviewComment comment = mock(GHPullRequestReviewComment.class);
    when(comment.getLine()).thenReturn(line);
    when(comment.getStartLine()).thenReturn(startLine);
    when(comment.getOriginalStartLine()).thenReturn(-1);
    when(comment.getDiffHunk()).thenReturn(diffHunk);
    return comment;
  }
}
