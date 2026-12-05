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

package com.googlesource.gerrit.plugins.github.oauth;

import static java.util.Objects.requireNonNull;

import com.google.common.base.Strings;
import com.google.gerrit.common.Nullable;
import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;
import java.time.Duration;
import java.time.Instant;

/**
 * A token of a GitHub user, as stored in the GitHub external ID of the user.
 *
 * <p>User tokens of GitHub Apps expire, unless the App opted out of it, and come with a refresh
 * token to get a new one. The refresh token can only be used once, and expires as well, after which
 * the user has to log in again.
 *
 * @param accessToken the token to call GitHub with.
 * @param refreshToken the token to get a new access token with, if the access token expires.
 * @param expiresAt when the access token expires, if it does.
 */
public record GitHubUserToken(
    String accessToken, @Nullable String refreshToken, @Nullable Instant expiresAt) {
  private static final Gson GSON = new GsonProvider().get();

  public GitHubUserToken {
    requireNonNull(accessToken);
  }

  /** Returns the token issued by GitHub at a given time. */
  static GitHubUserToken issued(OAuthProtocol.AccessToken token, Instant issuedAt) {
    return new GitHubUserToken(
        token.accessToken,
        Strings.emptyToNull(token.refreshToken),
        token.expiresIn > 0 ? issuedAt.plusSeconds(token.expiresIn) : null);
  }

  /**
   * Returns whether the access token expires within a given time from now, and can be refreshed.
   */
  boolean needsRefresh(Duration within) {
    return expiresAt != null
        && refreshToken != null
        && expiresAt.isBefore(Instant.now().plus(within));
  }

  /** Returns the token encoded as stored, before encryption. */
  String encode() {
    return GSON.toJson(new Stored(accessToken, refreshToken, expiresAt));
  }

  /**
   * Decodes a stored token, before encryption.
   *
   * <p>Tokens stored as the bare access token, which does not expire, are accepted.
   */
  static GitHubUserToken decode(String encoded) {
    if (!encoded.startsWith("{")) {
      return new GitHubUserToken(encoded, null, null);
    }
    try {
      Stored stored = GSON.fromJson(encoded, Stored.class);
      return new GitHubUserToken(stored.accessToken, stored.refreshToken, stored.expiresAt());
    } catch (JsonSyntaxException | NullPointerException e) {
      throw new IllegalArgumentException("Invalid stored GitHub token", e);
    }
  }

  @Override
  public String toString() {
    return "GitHubUserToken [expiresAt=" + expiresAt + "]";
  }

  private static class Stored {
    String accessToken;
    String refreshToken;
    Long expiresAt;

    Stored(String accessToken, String refreshToken, Instant expiresAt) {
      this.accessToken = accessToken;
      this.refreshToken = refreshToken;
      this.expiresAt = expiresAt == null ? null : expiresAt.getEpochSecond();
    }

    Instant expiresAt() {
      return expiresAt == null ? null : Instant.ofEpochSecond(expiresAt);
    }
  }
}
