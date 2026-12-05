// Copyright (C) 2015 The Android Open Source Project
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

package com.googlesource.gerrit.plugins.github.notification;

import static java.nio.charset.StandardCharsets.UTF_8;
import static javax.servlet.http.HttpServletResponse.SC_FORBIDDEN;
import static javax.servlet.http.HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
import static javax.servlet.http.HttpServletResponse.SC_NO_CONTENT;

import com.google.common.base.Function;
import com.google.common.base.Joiner;
import com.google.common.base.Strings;
import com.google.common.collect.Lists;
import com.google.common.io.CharStreams;
import com.google.gerrit.entities.Account;
import com.google.gerrit.extensions.registration.DynamicItem;
import com.google.gerrit.httpd.WebSession;
import com.google.gson.Gson;
import com.google.inject.Inject;
import com.google.inject.Injector;
import com.google.inject.Singleton;
import com.googlesource.gerrit.plugins.github.GitHubConfig;
import com.googlesource.gerrit.plugins.github.app.GitHubAppAccount;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.io.UnsupportedEncodingException;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.apache.commons.codec.DecoderException;
import org.apache.commons.codec.binary.Hex;
import org.apache.commons.lang3.StringUtils;
import org.kohsuke.github.GHEventPayload;
import org.kohsuke.github.GitHub;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handles webhook callbacks sent from Github. Delegates requests to implementations of {@link
 * WebhookEventHandler}.
 */
@Singleton
public class WebhookServlet extends HttpServlet {
  private static final long serialVersionUID = 1L;
  private static final Logger logger = LoggerFactory.getLogger(WebhookServlet.class);

  private static final String PACKAGE_NAME = WebhookServlet.class.getPackage().getName();
  private static final String SIGNATURE_PREFIX = "sha256=";
  private static final String HMAC_ALGORITHM = "HmacSHA256";

  private final Gson gson;

  private final Map<String, WebhookEventHandler<?>> handlerByName = new ConcurrentHashMap<>();
  private final Injector injector;
  private final GitHubConfig config;

  private final DynamicItem<WebSession> session;
  private final GitHubAppAccount appAccount;

  @Inject
  public WebhookServlet(
      GitHubConfig config,
      Gson gson,
      DynamicItem<WebSession> session,
      Injector injector,
      GitHubAppAccount appAccount) {
    this.injector = injector;
    this.config = config;
    this.gson = gson;
    this.session = session;
    this.appAccount = appAccount;
  }

  private WebhookEventHandler<?> getWebhookHandler(String name) {
    if (name == null) {
      logger.error("Null event name: cannot find any handler for it");
      return null;
    }

    WebhookEventHandler<?> handler = handlerByName.get(name);
    if (handler != null) {
      return handler;
    }

    try {
      String className = eventClassName(name);
      Class<?> clazz = Class.forName(className);
      handler = (WebhookEventHandler<?>) injector.getInstance(clazz);
      handlerByName.put(name, handler);
      logger.info("Loaded {}", clazz.getName());
    } catch (ClassNotFoundException e) {
      logger.info("Ignoring '{}' events, which are not handled", name);
    }

    return handler;
  }

  private String eventClassName(String name) {
    String[] nameParts = name.split("_");
    List<String> classNameParts =
        Lists.transform(
            Arrays.asList(nameParts),
            new Function<String, String>() {
              @Override
              public String apply(String part) {
                return Character.toUpperCase(part.charAt(0)) + part.substring(1);
              }
            });
    return PACKAGE_NAME + "." + Joiner.on("").join(classNameParts) + "Handler";
  }

  @Override
  protected void doPost(HttpServletRequest req, HttpServletResponse resp)
      throws ServletException, IOException {
    if (Strings.isNullOrEmpty(config.webhookSecret)) {
      logger.error("No webhookSecret defined: cannot verify GitHub events");
      resp.sendError(SC_INTERNAL_SERVER_ERROR);
      return;
    }

    WebhookEventHandler<?> handler = getWebhookHandler(req.getHeader("X-Github-Event"));
    if (handler == null) {
      // GitHub sends some events to every GitHub App, such as installation events.
      resp.setStatus(SC_NO_CONTENT);
      return;
    }

    try (BufferedReader reader = req.getReader()) {
      String body = Joiner.on("\n").join(CharStreams.readLines(reader));
      if (!validateSignature(
          req.getHeader("X-Hub-Signature-256"), body, req.getCharacterEncoding())) {
        logger.error("Signature mismatch to the payload");
        resp.sendError(SC_FORBIDDEN);
        return;
      }

      Account.Id appAccountId;
      try {
        appAccountId = appAccount.getId();
      } catch (IllegalStateException e) {
        logger.error("Cannot process GitHub events", e);
        resp.sendError(SC_INTERNAL_SERVER_ERROR);
        return;
      }
      session.get().setUserAccountId(appAccountId);

      if (callHandler(handler, body)) {
        resp.setStatus(SC_NO_CONTENT);
      } else {
        resp.sendError(SC_INTERNAL_SERVER_ERROR);
      }
    }
  }

  /**
   * Calls a handler with the payload of an event, parsed by github-api if it supports the event, or
   * as plain JSON otherwise.
   */
  private <T> boolean callHandler(WebhookEventHandler<T> handler, String jsonBody)
      throws IOException {
    Class<T> type = handler.getPayloadType();
    T payload =
        GHEventPayload.class.isAssignableFrom(type)
            ? type.cast(
                GitHub.offline()
                    .parseEventPayload(
                        new StringReader(jsonBody), type.asSubclass(GHEventPayload.class)))
            : gson.fromJson(jsonBody, type);
    if (payload != null) {
      return handler.doAction(payload);
    }
    logger.error(
        "Cannot decode JSON payload '" + jsonBody + "' into " + handler.getPayloadType().getName());
    return false;
  }

  /**
   * Validates the signature of a payload sent by GitHub, computed with the webhook secret.
   *
   * @param signatureHeader the X-Hub-Signature-256 header of the request.
   * @param body the body of the request.
   * @return whether the signature matches the payload.
   * @see <a
   *     href="https://docs.github.com/en/webhooks/using-webhooks/validating-webhook-deliveries">
   *     Validating webhook deliveries</a>
   */
  private boolean validateSignature(String signatureHeader, String body, String encoding)
      throws UnsupportedEncodingException {
    if (!StringUtils.startsWith(signatureHeader, SIGNATURE_PREFIX)) {
      logger.error("Missing or unsupported webhook signature: {}", signatureHeader);
      return false;
    }
    byte[] signature;
    try {
      signature = Hex.decodeHex(signatureHeader.substring(SIGNATURE_PREFIX.length()).toCharArray());
    } catch (DecoderException e) {
      logger.error("Invalid signature: {}", signatureHeader);
      return false;
    }
    byte[] payload = body.getBytes(encoding == null ? "UTF-8" : encoding);
    return MessageDigest.isEqual(signature, getExpectedSignature(payload));
  }

  private byte[] getExpectedSignature(byte[] payload) {
    try {
      Mac hmac = Mac.getInstance(HMAC_ALGORITHM);
      hmac.init(new SecretKeySpec(config.webhookSecret.getBytes(UTF_8), HMAC_ALGORITHM));
      return hmac.doFinal(payload);
    } catch (NoSuchAlgorithmException | InvalidKeyException e) {
      throw new IllegalStateException(HMAC_ALGORITHM + " must be supported", e);
    }
  }
}
