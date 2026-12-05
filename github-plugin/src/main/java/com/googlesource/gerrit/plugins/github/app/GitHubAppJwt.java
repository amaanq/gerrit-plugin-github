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

import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.charset.StandardCharsets.UTF_8;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.io.BaseEncoding;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.kohsuke.github.authorization.AuthorizationProvider;

/**
 * Authenticates as a GitHub App, with JSON Web Tokens signed by the private key of the App.
 *
 * <p>Tokens are valid for {@link #VALIDITY}, and reused until shortly before they expire.
 */
public class GitHubAppJwt implements AuthorizationProvider {
  @VisibleForTesting static final Duration VALIDITY = Duration.ofMinutes(9);

  /** How far back to date tokens, to make up for the clock of GitHub being behind. */
  @VisibleForTesting static final Duration CLOCK_DRIFT = Duration.ofMinutes(1);

  private static final Duration RENEWAL = Duration.ofMinutes(1);
  private static final BaseEncoding BASE64URL = BaseEncoding.base64Url().omitPadding();

  /** The DER encoding of the rsaEncryption algorithm identifier, for wrapping PKCS#1 keys. */
  private static final byte[] RSA_ALGORITHM_IDENTIFIER =
      BaseEncoding.base16().decode("300D06092A864886F70D0101010500");

  private final long appId;
  private final PrivateKey privateKey;
  private final Clock clock;

  private String token;
  private Instant tokenExpiry = Instant.MIN;

  /**
   * @param appId the ID of the App.
   * @param privateKey the private key of the App, as a PEM file.
   */
  public static GitHubAppJwt fromPemFile(long appId, Path privateKey) throws IOException {
    try {
      return new GitHubAppJwt(
          appId, parsePrivateKey(Files.readString(privateKey, US_ASCII)), Clock.systemUTC());
    } catch (GeneralSecurityException | IllegalArgumentException e) {
      throw new IOException("Cannot read GitHub App private key " + privateKey, e);
    }
  }

  @VisibleForTesting
  GitHubAppJwt(long appId, PrivateKey privateKey, Clock clock) {
    this.appId = appId;
    this.privateKey = privateKey;
    this.clock = clock;
  }

  @Override
  public synchronized String getEncodedAuthorization() throws IOException {
    Instant now = clock.instant();
    if (now.plus(RENEWAL).isAfter(tokenExpiry)) {
      Instant issuedAt = now.minus(CLOCK_DRIFT);
      tokenExpiry = issuedAt.plus(VALIDITY);
      token = sign(issuedAt, tokenExpiry);
    }
    return "Bearer " + token;
  }

  private String sign(Instant issuedAt, Instant expiry) throws IOException {
    String header = encode("{\"alg\":\"RS256\",\"typ\":\"JWT\"}");
    String claims =
        encode(
            String.format(
                "{\"iat\":%d,\"exp\":%d,\"iss\":%d}",
                issuedAt.getEpochSecond(), expiry.getEpochSecond(), appId));
    String content = header + "." + claims;
    try {
      Signature signature = Signature.getInstance("SHA256withRSA");
      signature.initSign(privateKey);
      signature.update(content.getBytes(US_ASCII));
      return content + "." + BASE64URL.encode(signature.sign());
    } catch (GeneralSecurityException e) {
      throw new IOException("Cannot sign GitHub App token", e);
    }
  }

  private static String encode(String json) {
    return BASE64URL.encode(json.getBytes(UTF_8));
  }

  /**
   * Parses an RSA private key in PEM format, either as PKCS#8 ("PRIVATE KEY"), or as PKCS#1 ("RSA
   * PRIVATE KEY") like GitHub generates them.
   */
  @VisibleForTesting
  static PrivateKey parsePrivateKey(String pem) throws GeneralSecurityException {
    boolean pkcs1 = pem.contains("-----BEGIN RSA PRIVATE KEY-----");
    String base64 = pem.replaceAll("-----(BEGIN|END) [A-Z ]+-----", "").replaceAll("\\s", "");
    byte[] der = BaseEncoding.base64().decode(base64);
    return KeyFactory.getInstance("RSA")
        .generatePrivate(new PKCS8EncodedKeySpec(pkcs1 ? wrapPkcs1(der) : der));
  }

  /** Wraps a PKCS#1 RSA private key into a PKCS#8 PrivateKeyInfo. */
  private static byte[] wrapPkcs1(byte[] pkcs1) {
    ByteArrayOutputStream content = new ByteArrayOutputStream();
    content.writeBytes(new byte[] {0x02, 0x01, 0x00}); // version 0
    content.writeBytes(RSA_ALGORITHM_IDENTIFIER);
    writeDer(content, 0x04, pkcs1);
    ByteArrayOutputStream privateKeyInfo = new ByteArrayOutputStream();
    writeDer(privateKeyInfo, 0x30, content.toByteArray());
    return privateKeyInfo.toByteArray();
  }

  private static void writeDer(ByteArrayOutputStream out, int tag, byte[] value) {
    out.write(tag);
    int length = value.length;
    if (length < 0x80) {
      out.write(length);
    } else {
      int lengthBytes = (Integer.SIZE - Integer.numberOfLeadingZeros(length) + 7) / 8;
      out.write(0x80 | lengthBytes);
      for (int i = lengthBytes - 1; i >= 0; i--) {
        out.write(length >>> (8 * i));
      }
    }
    out.writeBytes(value);
  }
}
