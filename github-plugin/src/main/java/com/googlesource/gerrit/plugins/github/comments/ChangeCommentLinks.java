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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The links between the comments of a change and the comments of its pull request on GitHub, to
 * keep threads and their resolution in sync both ways.
 */
public class ChangeCommentLinks {
  private static class CommentLink {
    String gerrit;
    long github;

    CommentLink(String gerrit, long github) {
      this.gerrit = gerrit;
      this.github = github;
    }
  }

  private List<CommentLink> comments = new ArrayList<>();
  private Map<Integer, Long> voteReviews = new HashMap<>();

  /** Links a comment of the change to a review comment of the pull request. */
  public void link(String gerritUuid, long gitHubId) {
    comments.removeIf(c -> c.gerrit.equals(gerritUuid) || c.github == gitHubId);
    comments.add(new CommentLink(gerritUuid, gitHubId));
  }

  /** Returns the review comment of the pull request that a comment of the change is linked to. */
  public Optional<Long> gitHubIdOf(String gerritUuid) {
    return comments.stream()
        .filter(c -> c.gerrit.equals(gerritUuid))
        .map(c -> c.github)
        .findFirst();
  }

  /** Returns the comment of the change that a review comment of the pull request is linked to. */
  public Optional<String> gerritUuidOf(long gitHubId) {
    return comments.stream().filter(c -> c.github == gitHubId).map(c -> c.gerrit).findFirst();
  }

  /** Records the review of the pull request that carries the latest vote of an account. */
  public void setVoteReview(int accountId, long reviewId) {
    voteReviews.put(accountId, reviewId);
  }

  /** Forgets the review that carries the latest vote of an account, returning it if any. */
  public Optional<Long> removeVoteReview(int accountId) {
    return Optional.ofNullable(voteReviews.remove(accountId));
  }

  /** Returns the review of the pull request that carries the latest vote of an account. */
  public Optional<Long> voteReviewOf(int accountId) {
    return Optional.ofNullable(voteReviews.get(accountId));
  }

  void ensureInitialized() {
    if (comments == null) {
      comments = new ArrayList<>();
    }
    if (voteReviews == null) {
      voteReviews = new HashMap<>();
    }
  }
}
