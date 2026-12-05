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

import com.google.common.annotations.VisibleForTesting;
import com.google.gerrit.common.Nullable;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.googlesource.gerrit.plugins.github.GitHubConfig;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Calls the GitHub REST and GraphQL APIs as the installation of the GitHub App on a repository, for
 * what github-api does not support, such as review comments on lines and review threads.
 */
@Singleton
public class GitHubAppApi {
  /** An error response of the GitHub API. */
  public static class GitHubApiException extends IOException {
    private static final long serialVersionUID = 1L;

    private final int status;

    GitHubApiException(int status, String message) {
      super(message);
      this.status = status;
    }

    /** Returns the HTTP status of the response, or 200 for GraphQL errors. */
    public int getStatus() {
      return status;
    }
  }

  private static final Duration TOKEN_MINIMUM_VALIDITY = Duration.ofMinutes(5);
  private static final int MAX_ERROR_LENGTH = 1000;

  private final GitHubApp gitHubApp;
  private final String apiUrl;
  private final HttpClient client;
  private final Duration readTimeout;
  private final Gson gson = new Gson();

  @Inject
  GitHubAppApi(GitHubApp gitHubApp, GitHubConfig config) {
    this(
        gitHubApp,
        config.gitHubApiUrl,
        Duration.ofMillis(config.httpConnectionTimeout),
        Duration.ofMillis(config.httpReadTimeout));
  }

  @VisibleForTesting
  GitHubAppApi(
      GitHubApp gitHubApp, String apiUrl, Duration connectionTimeout, Duration readTimeout) {
    this.gitHubApp = gitHubApp;
    this.apiUrl = apiUrl;
    HttpClient.Builder builder = HttpClient.newBuilder();
    if (!connectionTimeout.isZero()) {
      builder.connectTimeout(connectionTimeout);
    }
    this.client = builder.build();
    this.readTimeout = readTimeout;
  }

  /**
   * Sends a request to the REST API.
   *
   * @param repository the repository whose installation of the App to act as, as owner/name.
   * @param method the HTTP method.
   * @param path the path of the endpoint, such as /repos/owner/name/pulls/1/reviews.
   * @param body the JSON body of the request, if any.
   * @return the JSON body of the response, or JSON null if there is none.
   */
  public JsonElement request(
      String repository, String method, String path, @Nullable JsonElement body)
      throws IOException {
    HttpResponse<String> response = send(repository, method, apiUrl + path, body);
    if (response.statusCode() >= 300) {
      throw new GitHubApiException(
          response.statusCode(),
          method
              + " "
              + path
              + " failed with "
              + response.statusCode()
              + ": "
              + abbreviate(response.body()));
    }
    String responseBody = response.body();
    return responseBody == null || responseBody.isBlank()
        ? JsonNull.INSTANCE
        : JsonParser.parseString(responseBody);
  }

  /**
   * Sends a query or a mutation to the GraphQL API.
   *
   * @param repository the repository whose installation of the App to act as, as owner/name.
   * @return the data of the response.
   */
  public JsonObject graphQl(String repository, String query, JsonObject variables)
      throws IOException {
    JsonObject body = new JsonObject();
    body.addProperty("query", query);
    body.add("variables", variables);
    HttpResponse<String> response = send(repository, "POST", graphQlUrl(apiUrl), body);
    if (response.statusCode() >= 300) {
      throw new GitHubApiException(
          response.statusCode(),
          "GraphQL request failed with "
              + response.statusCode()
              + ": "
              + abbreviate(response.body()));
    }
    JsonObject result = JsonParser.parseString(response.body()).getAsJsonObject();
    if (result.has("errors")) {
      throw new GitHubApiException(
          response.statusCode(),
          "GraphQL request failed: " + abbreviate(result.get("errors").toString()));
    }
    return result.getAsJsonObject("data");
  }

  private HttpResponse<String> send(
      String repository, String method, String url, @Nullable JsonElement body) throws IOException {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create(url))
            .header(
                "Authorization",
                "token " + gitHubApp.getInstallationToken(repository, TOKEN_MINIMUM_VALIDITY))
            .header("Accept", "application/vnd.github+json")
            .method(
                method,
                body == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(gson.toJson(body)));
    if (body != null) {
      request.header("Content-Type", "application/json");
    }
    if (!readTimeout.isZero()) {
      request.timeout(readTimeout);
    }
    try {
      return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("Interrupted while calling GitHub", e);
    }
  }

  /**
   * Returns the URL of the GraphQL API, which is next to the REST API on GitHub Enterprise Server,
   * where the REST API is under /api/v3, and under the REST API on GitHub.com.
   */
  @VisibleForTesting
  static String graphQlUrl(String apiUrl) {
    return apiUrl.endsWith("/api/v3")
        ? apiUrl.substring(0, apiUrl.length() - "/v3".length()) + "/graphql"
        : apiUrl + "/graphql";
  }

  private static String abbreviate(String text) {
    return text.length() > MAX_ERROR_LENGTH ? text.substring(0, MAX_ERROR_LENGTH) + "..." : text;
  }
}
