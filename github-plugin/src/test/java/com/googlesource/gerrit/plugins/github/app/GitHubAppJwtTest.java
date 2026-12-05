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

package com.googlesource.gerrit.plugins.github.app;

import static com.google.common.truth.Truth.assertThat;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.charset.StandardCharsets.UTF_8;

import com.google.common.io.BaseEncoding;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import org.junit.BeforeClass;
import org.junit.Test;

public class GitHubAppJwtTest {
  private static final Instant NOW = Instant.parse("2026-12-05T12:00:00Z");
  private static final BaseEncoding BASE64URL = BaseEncoding.base64Url().omitPadding();

  private static KeyPair keyPair;

  @BeforeClass
  public static void generateKeyPair() throws Exception {
    KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    keyPair = generator.generateKeyPair();
  }

  @Test
  public void parsesPkcs8PrivateKey() throws Exception {
    byte[] pkcs8 = keyPair.getPrivate().getEncoded();
    assertThat(GitHubAppJwt.parsePrivateKey(pem("PRIVATE KEY", pkcs8)).getEncoded())
        .isEqualTo(pkcs8);
  }

  @Test
  public void parsesPkcs1PrivateKey() throws Exception {
    byte[] pkcs8 = keyPair.getPrivate().getEncoded();
    // The PKCS#1 key is the content of the octet string that ends the PKCS#8 encoding of a
    // 2048-bit RSA key, after a header of fixed size.
    byte[] pkcs1 = Arrays.copyOfRange(pkcs8, 26, pkcs8.length);
    assertThat(GitHubAppJwt.parsePrivateKey(pem("RSA PRIVATE KEY", pkcs1)).getEncoded())
        .isEqualTo(pkcs8);
  }

  @Test
  public void signsToken() throws Exception {
    String authorization = jwt(NOW).getEncodedAuthorization();
    assertThat(authorization).startsWith("Bearer ");

    List<String> parts = Arrays.asList(authorization.substring("Bearer ".length()).split("\\."));
    assertThat(parts).hasSize(3);
    assertThat(decode(parts.get(0)).get("alg").getAsString()).isEqualTo("RS256");
    JsonObject claims = decode(parts.get(1));
    Instant issuedAt = NOW.minus(GitHubAppJwt.CLOCK_DRIFT);
    assertThat(claims.get("iss").isJsonPrimitive()).isTrue();
    assertThat(claims.get("iss").getAsJsonPrimitive().isNumber()).isTrue();
    assertThat(claims.get("iss").getAsLong()).isEqualTo(42);
    assertThat(claims.get("iat").getAsLong()).isEqualTo(issuedAt.getEpochSecond());
    assertThat(claims.get("exp").getAsLong())
        .isEqualTo(issuedAt.plus(GitHubAppJwt.VALIDITY).getEpochSecond());

    Signature signature = Signature.getInstance("SHA256withRSA");
    signature.initVerify(keyPair.getPublic());
    signature.update((parts.get(0) + "." + parts.get(1)).getBytes(US_ASCII));
    assertThat(signature.verify(BASE64URL.decode(parts.get(2)))).isTrue();
  }

  @Test
  public void reusesTokenUntilItIsAboutToExpire() throws Exception {
    MutableClock clock = new MutableClock(NOW);
    GitHubAppJwt jwt = new GitHubAppJwt(42, keyPair.getPrivate(), clock);
    String first = jwt.getEncodedAuthorization();

    clock.now = NOW.plus(Duration.ofMinutes(5));
    assertThat(jwt.getEncodedAuthorization()).isEqualTo(first);

    clock.now = NOW.plus(Duration.ofSeconds(450));
    assertThat(jwt.getEncodedAuthorization()).isNotEqualTo(first);
  }

  private static GitHubAppJwt jwt(Instant now) {
    return new GitHubAppJwt(42, keyPair.getPrivate(), Clock.fixed(now, ZoneOffset.UTC));
  }

  private static String pem(String type, byte[] der) {
    return "-----BEGIN "
        + type
        + "-----\n"
        + BaseEncoding.base64().withSeparator("\n", 64).encode(der)
        + "\n-----END "
        + type
        + "-----\n";
  }

  private static JsonObject decode(String part) {
    return JsonParser.parseString(new String(BASE64URL.decode(part), UTF_8)).getAsJsonObject();
  }

  private static class MutableClock extends Clock {
    Instant now;

    MutableClock(Instant now) {
      this.now = now;
    }

    @Override
    public Instant instant() {
      return now;
    }

    @Override
    public ZoneOffset getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(java.time.ZoneId zone) {
      return this;
    }
  }
}
