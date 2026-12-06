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

package com.googlesource.gerrit.plugins.github.ci;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.gerrit.extensions.restapi.Response;
import com.google.gerrit.extensions.restapi.RestReadView;
import com.google.gerrit.server.change.RevisionResource;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.googlesource.gerrit.plugins.github.app.GitHubAppApi;
import com.googlesource.gerrit.plugins.github.app.GitHubAppApi.GitHubApiException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;

/**
 * Lists the check runs of a patch set on GitHub, the latest of each check, for the Checks tab of
 * the change.
 */
@Singleton
public class GetCiRuns implements RestReadView<RevisionResource> {
  /** A check run, as shown on the Checks tab. */
  public static class CiRunInfo {
    public String name;
    public String status;
    public String conclusion;
    public String url;
    public String startedAt;
    public String completedAt;

    /** The label that the run is voted on, for the one check that the project waits for. */
    public String label;
  }

  // The Checks tab polls every open change, so GitHub is asked at most this often per commit.
  private static final Duration CACHE_EXPIRY = Duration.ofSeconds(20);
  private static final int PAGE_SIZE = 100;
  private static final int MAX_PAGES = 10;

  private final CiConfig.Loader ciConfigs;
  private final GitHubAppApi gitHubAppApi;
  private final Cache<String, List<CiRunInfo>> runsBySha =
      CacheBuilder.newBuilder().expireAfterWrite(CACHE_EXPIRY).maximumSize(1000).build();

  @Inject
  GetCiRuns(CiConfig.Loader ciConfigs, GitHubAppApi gitHubAppApi) {
    this.ciConfigs = ciConfigs;
    this.gitHubAppApi = gitHubAppApi;
  }

  @Override
  public Response<List<CiRunInfo>> apply(RevisionResource revision) throws Exception {
    Optional<CiConfig> ci = ciConfigs.of(revision.getProject());
    if (ci.isEmpty()) {
      return Response.ok(List.of());
    }
    String sha = revision.getPatchSet().commitId().name();
    try {
      return Response.ok(
          runsBySha.get(ci.get().repository() + "@" + sha, () -> fetch(ci.get(), sha)));
    } catch (ExecutionException e) {
      throw e.getCause() instanceof Exception cause ? cause : e;
    }
  }

  private List<CiRunInfo> fetch(CiConfig ci, String sha) throws Exception {
    Map<String, JsonObject> latestByName = new LinkedHashMap<>();
    for (int page = 1; page <= MAX_PAGES; page++) {
      JsonArray checkRuns;
      try {
        checkRuns =
            gitHubAppApi
                .request(
                    ci.repository(),
                    "GET",
                    String.format(
                        "/repos/%s/commits/%s/check-runs?per_page=%d&page=%d",
                        ci.repository(), sha, PAGE_SIZE, page),
                    null)
                .getAsJsonObject()
                .getAsJsonArray("check_runs");
      } catch (GitHubApiException e) {
        // The commit of a patch set that is not pushed yet is not in the repository.
        if (e.getStatus() == 404 || e.getStatus() == 422) {
          return List.of();
        }
        throw e;
      }
      for (JsonElement element : checkRuns) {
        JsonObject run = element.getAsJsonObject();
        String name = run.get("name").getAsString();
        JsonObject previous = latestByName.get(name);
        if (previous == null || previous.get("id").getAsLong() < run.get("id").getAsLong()) {
          latestByName.put(name, run);
        }
      }
      if (checkRuns.size() < PAGE_SIZE) {
        break;
      }
    }
    List<CiRunInfo> runs = new ArrayList<>();
    for (JsonObject run : latestByName.values()) {
      CiRunInfo info = new CiRunInfo();
      info.name = run.get("name").getAsString();
      info.status = stringOf(run, "status");
      info.conclusion = stringOf(run, "conclusion");
      info.url = stringOf(run, "html_url");
      info.startedAt = stringOf(run, "started_at");
      info.completedAt = stringOf(run, "completed_at");
      info.label = info.name.equals(ci.check()) ? ci.label() : null;
      runs.add(info);
    }
    return runs;
  }

  private static String stringOf(JsonObject object, String member) {
    JsonElement value = object.get(member);
    return value == null || value.isJsonNull() ? null : value.getAsString();
  }
}
