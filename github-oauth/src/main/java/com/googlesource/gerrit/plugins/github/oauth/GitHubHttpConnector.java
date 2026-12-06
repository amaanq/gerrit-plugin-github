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

package com.googlesource.gerrit.plugins.github.oauth;

import com.google.common.io.ByteStreams;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.kohsuke.github.connector.GitHubConnector;
import org.kohsuke.github.connector.GitHubConnectorRequest;
import org.kohsuke.github.connector.GitHubConnectorResponse;

/**
 * Connects to GitHub through the Java HTTP client, which unlike {@link java.net.HttpURLConnection}
 * supports the PATCH requests that GitHub uses to update issues and pull requests.
 */
@Singleton
public class GitHubHttpConnector implements GitHubConnector {
  private final HttpClient client;
  private final Duration readTimeout;

  @Inject
  public GitHubHttpConnector(final GitHubOAuthConfig config) {
    HttpClient.Builder builder =
        HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL);
    if (config.httpConnectionTimeout > 0) {
      builder.connectTimeout(Duration.ofMillis(config.httpConnectionTimeout));
    }
    this.client = builder.build();
    this.readTimeout =
        config.httpReadTimeout > 0 ? Duration.ofMillis(config.httpReadTimeout) : null;
  }

  @Override
  public GitHubConnectorResponse send(GitHubConnectorRequest request) throws IOException {
    HttpRequest.Builder builder = HttpRequest.newBuilder();
    try {
      builder.uri(request.url().toURI());
    } catch (URISyntaxException e) {
      throw new IOException("Invalid URL " + request.url(), e);
    }
    if (readTimeout != null) {
      builder.timeout(readTimeout);
    }
    for (Map.Entry<String, List<String>> header : request.allHeaders().entrySet()) {
      if (header.getValue() != null) {
        builder.header(header.getKey(), String.join(",", header.getValue()));
      }
    }
    BodyPublisher body =
        request.hasBody()
            ? BodyPublishers.ofByteArray(ByteStreams.toByteArray(request.body()))
            : BodyPublishers.noBody();
    builder.method(request.method(), body);

    try {
      return new Response(request, client.send(builder.build(), BodyHandlers.ofInputStream()));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw (InterruptedIOException) new InterruptedIOException(e.getMessage()).initCause(e);
    }
  }

  private static class Response extends GitHubConnectorResponse {
    private final HttpResponse<InputStream> response;

    Response(GitHubConnectorRequest request, HttpResponse<InputStream> response) {
      super(request, response.statusCode(), response.headers().map());
      this.response = response;
    }

    @Override
    public InputStream bodyStream() throws IOException {
      return wrapStream(response.body());
    }

    @Override
    public void close() throws IOException {
      response.body().close();
    }
  }
}
