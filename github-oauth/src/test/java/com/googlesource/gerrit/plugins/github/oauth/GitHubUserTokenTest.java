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

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;

import java.time.Duration;
import java.time.Instant;
import org.junit.Test;

public class GitHubUserTokenTest {
  private static final Duration RENEWAL = Duration.ofMinutes(5);

  @Test
  public void issuedTokenExpiresAfterItsLifetime() {
    Instant issuedAt = Instant.ofEpochSecond(1_000_000);

    GitHubUserToken token = GitHubUserToken.issued(accessToken("ghu_a", "ghr_a", 28800), issuedAt);

    assertThat(token.accessToken()).isEqualTo("ghu_a");
    assertThat(token.refreshToken()).isEqualTo("ghr_a");
    assertThat(token.expiresAt()).isEqualTo(issuedAt.plusSeconds(28800));
  }

  @Test
  public void issuedTokenWithoutLifetimeDoesNotExpire() {
    GitHubUserToken token = GitHubUserToken.issued(accessToken("ghu_a", null, 0), Instant.now());

    assertThat(token.refreshToken()).isNull();
    assertThat(token.expiresAt()).isNull();
  }

  @Test
  public void encodedTokenDecodesToItself() {
    GitHubUserToken token = new GitHubUserToken("ghu_a", "ghr_a", Instant.ofEpochSecond(1_000_000));

    assertThat(GitHubUserToken.decode(token.encode())).isEqualTo(token);
  }

  @Test
  public void encodedTokenWithoutExpiryDecodesToItself() {
    GitHubUserToken token = new GitHubUserToken("ghu_a", null, null);

    assertThat(GitHubUserToken.decode(token.encode())).isEqualTo(token);
  }

  @Test
  public void bareAccessTokenDecodesToTokenWithoutExpiry() {
    assertThat(GitHubUserToken.decode("gho_a")).isEqualTo(new GitHubUserToken("gho_a", null, null));
  }

  @Test
  public void invalidEncodedTokenIsRejected() {
    assertThrows(IllegalArgumentException.class, () -> GitHubUserToken.decode("{\"foo\":1}"));
  }

  @Test
  public void tokenAboutToExpireNeedsRefresh() {
    GitHubUserToken token =
        new GitHubUserToken("ghu_a", "ghr_a", Instant.now().plus(Duration.ofMinutes(1)));

    assertThat(token.needsRefresh(RENEWAL)).isTrue();
  }

  @Test
  public void tokenNotAboutToExpireDoesNotNeedRefresh() {
    GitHubUserToken token =
        new GitHubUserToken("ghu_a", "ghr_a", Instant.now().plus(Duration.ofHours(1)));

    assertThat(token.needsRefresh(RENEWAL)).isFalse();
  }

  @Test
  public void tokenWithoutRefreshTokenDoesNotNeedRefresh() {
    GitHubUserToken token =
        new GitHubUserToken("ghu_a", null, Instant.now().plus(Duration.ofMinutes(1)));

    assertThat(token.needsRefresh(RENEWAL)).isFalse();
  }

  @Test
  public void toStringDoesNotLeakTokens() {
    GitHubUserToken token = new GitHubUserToken("ghu_secret", "ghr_secret", null);

    assertThat(token.toString()).doesNotContain("secret");
  }

  private static OAuthProtocol.AccessToken accessToken(
      String accessToken, String refreshToken, long expiresIn) {
    OAuthProtocol.AccessToken token = new OAuthProtocol.AccessToken(accessToken);
    token.refreshToken = refreshToken;
    token.expiresIn = expiresIn;
    return token;
  }
}
