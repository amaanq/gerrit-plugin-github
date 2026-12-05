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
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class GitHubAppApiTest {
  private static final String REPOSITORY = "owner/name";

  private HttpServer server;
  private GitHubAppApi api;
  private final AtomicReference<String> requestLine = new AtomicReference<>();
  private final AtomicReference<String> authorization = new AtomicReference<>();
  private final AtomicReference<String> requestBody = new AtomicReference<>();
  private int responseStatus;
  private String responseBody;

  @Before
  public void setUp() throws Exception {
    server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          requestLine.set(exchange.getRequestMethod() + " " + exchange.getRequestURI());
          authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
          requestBody.set(new String(exchange.getRequestBody().readAllBytes(), UTF_8));
          byte[] response = responseBody.getBytes(UTF_8);
          exchange.sendResponseHeaders(responseStatus, response.length == 0 ? -1 : response.length);
          try (OutputStream out = exchange.getResponseBody()) {
            out.write(response);
          }
        });
    server.start();

    GitHubApp gitHubApp = mock(GitHubApp.class);
    when(gitHubApp.getInstallationToken(eq(REPOSITORY), any())).thenReturn("installation-token");
    api =
        new GitHubAppApi(
            gitHubApp,
            "http://localhost:" + server.getAddress().getPort(),
            Duration.ofSeconds(5),
            Duration.ofSeconds(5));
  }

  @After
  public void tearDown() {
    server.stop(0);
  }

  @Test
  public void requestSendsJsonAsTheInstallation() throws Exception {
    responseStatus = 201;
    responseBody = "{\"id\":42}";
    JsonObject body = new JsonObject();
    body.addProperty("body", "Hello");

    JsonObject response =
        api.request(REPOSITORY, "POST", "/repos/owner/name/issues/1/comments", body)
            .getAsJsonObject();

    assertThat(requestLine.get()).isEqualTo("POST /repos/owner/name/issues/1/comments");
    assertThat(authorization.get()).isEqualTo("token installation-token");
    assertThat(JsonParser.parseString(requestBody.get())).isEqualTo(body);
    assertThat(response.get("id").getAsInt()).isEqualTo(42);
  }

  @Test
  public void requestWithoutResponseBodyReturnsJsonNull() throws Exception {
    responseStatus = 204;
    responseBody = "";

    assertThat(api.request(REPOSITORY, "DELETE", "/some/path", null).isJsonNull()).isTrue();
  }

  @Test
  public void failedRequestThrowsWithItsStatus() {
    responseStatus = 422;
    responseBody = "{\"message\":\"Unprocessable\"}";

    GitHubAppApi.GitHubApiException e =
        assertThrows(
            GitHubAppApi.GitHubApiException.class,
            () -> api.request(REPOSITORY, "POST", "/some/path", new JsonObject()));

    assertThat(e.getStatus()).isEqualTo(422);
    assertThat(e).hasMessageThat().contains("Unprocessable");
  }

  @Test
  public void graphQlReturnsTheData() throws Exception {
    responseStatus = 200;
    responseBody = "{\"data\":{\"viewer\":{\"login\":\"app[bot]\"}}}";
    JsonObject variables = new JsonObject();
    variables.addProperty("id", "T_1");

    JsonObject data = api.graphQl(REPOSITORY, "query { viewer { login } }", variables);

    assertThat(requestLine.get()).isEqualTo("POST /graphql");
    JsonObject sent = JsonParser.parseString(requestBody.get()).getAsJsonObject();
    assertThat(sent.get("query").getAsString()).isEqualTo("query { viewer { login } }");
    assertThat(sent.get("variables")).isEqualTo(variables);
    assertThat(data.getAsJsonObject("viewer").get("login").getAsString()).isEqualTo("app[bot]");
  }

  @Test
  public void graphQlErrorsThrow() {
    responseStatus = 200;
    responseBody = "{\"errors\":[{\"message\":\"Could not resolve to a node\"}]}";

    GitHubAppApi.GitHubApiException e =
        assertThrows(
            GitHubAppApi.GitHubApiException.class,
            () -> api.graphQl(REPOSITORY, "query { node(id: \"x\") { id } }", new JsonObject()));

    assertThat(e).hasMessageThat().contains("Could not resolve to a node");
  }

  @Test
  public void graphQlUrlOfGitHubIsUnderTheRestApi() {
    assertThat(GitHubAppApi.graphQlUrl("https://api.github.com"))
        .isEqualTo("https://api.github.com/graphql");
  }

  @Test
  public void graphQlUrlOfGitHubEnterpriseIsNextToTheRestApi() {
    assertThat(GitHubAppApi.graphQlUrl("https://github.example.com/api/v3"))
        .isEqualTo("https://github.example.com/api/graphql");
  }
}
