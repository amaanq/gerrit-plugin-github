// Copyright (C) 2023 The Android Open Source Project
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

package com.googlesource.gerrit.plugins.github;

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.googlesource.gerrit.plugins.github.filters.GitHubGroupCacheRefreshFilter;
import com.googlesource.gerrit.plugins.github.group.GitHubGroupsCache;
import com.googlesource.gerrit.plugins.github.groups.OrganizationStructure;
import javax.servlet.FilterChain;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import org.junit.Before;
import org.junit.Test;

public class GitHubGroupCacheRefreshFilterTest {
  private static final FilterChain NOOP_FILTER_CHAIN_TEST = (req, res) -> {};
  private static final String GITHUB_USERNAME_TEST = "somegithubuser";
  private static final OrganizationStructure GITHUB_USER_ORGANIZATION = new OrganizationStructure();

  private LoadingCache<String, OrganizationStructure> groupsByUsernameCache;
  private GitHubGroupCacheRefreshFilter filter;
  private FakeGroupCacheLoader groupsCacheLoader;
  private int initialLoadCount;

  private static class FakeGroupCacheLoader extends CacheLoader<String, OrganizationStructure> {
    private final String username;
    private final OrganizationStructure organizationStructure;
    private int loadCount;

    FakeGroupCacheLoader(String username, OrganizationStructure organizationStructure) {
      this.username = username;
      this.organizationStructure = organizationStructure;
    }

    @Override
    public OrganizationStructure load(String u) throws Exception {
      if (u.equals(username)) {
        loadCount++;
        return organizationStructure;
      } else {
        return null;
      }
    }

    public int getLoadCount() {
      return loadCount;
    }
  }

  @Before
  public void setUp() throws Exception {
    groupsCacheLoader = new FakeGroupCacheLoader(GITHUB_USERNAME_TEST, GITHUB_USER_ORGANIZATION);
    groupsByUsernameCache = CacheBuilder.newBuilder().build(groupsCacheLoader);
    filter =
        new GitHubGroupCacheRefreshFilter(
            new GitHubGroupsCache(groupsByUsernameCache, () -> GITHUB_USERNAME_TEST));
    // Trigger the initial load of the groups cache
    assertThat(groupsByUsernameCache.get(GITHUB_USERNAME_TEST)).isEqualTo(GITHUB_USER_ORGANIZATION);
    initialLoadCount = groupsCacheLoader.getLoadCount();
  }

  @Test
  public void shouldReloadGroupsUponSuccessfulLogin() throws Exception {
    HttpSession session = new FakeHttpSession();
    filter.doFilter(
        newFinalLoginRequest(session), newFinalLoginRedirectWithCookie(), NOOP_FILTER_CHAIN_TEST);
    filter.doFilter(newHomepageRequest(session), newResponse(), NOOP_FILTER_CHAIN_TEST);

    assertThat(groupsByUsernameCache.get(GITHUB_USERNAME_TEST)).isEqualTo(GITHUB_USER_ORGANIZATION);
    assertThat(groupsCacheLoader.getLoadCount()).isEqualTo(initialLoadCount + 1);
  }

  @Test
  public void shouldNotReloadGroupsOnRegularRequests() throws Exception {
    filter.doFilter(newHomepageRequest(null), newResponse(), NOOP_FILTER_CHAIN_TEST);
    filter.doFilter(newHomepageRequest(null), newResponse(), NOOP_FILTER_CHAIN_TEST);

    assertThat(groupsByUsernameCache.get(GITHUB_USERNAME_TEST)).isEqualTo(GITHUB_USER_ORGANIZATION);
    assertThat(groupsCacheLoader.getLoadCount()).isEqualTo(initialLoadCount);
  }

  private static HttpServletRequest newHomepageRequest(HttpSession session) {
    return newRequest("/", null, session);
  }

  private static HttpServletRequest newFinalLoginRequest(HttpSession session) {
    return newRequest("/login", "final=true", session);
  }

  private static HttpServletRequest newRequest(
      String requestUri, String queryString, HttpSession session) {
    HttpServletRequest req = mock(HttpServletRequest.class);
    when(req.getRequestURI()).thenReturn(requestUri);
    when(req.getQueryString()).thenReturn(queryString);
    when(req.getSession()).thenReturn(session);
    when(req.getSession(false)).thenReturn(session);
    return req;
  }

  private static HttpServletResponse newResponse() {
    return mock(HttpServletResponse.class);
  }

  private static HttpServletResponse newFinalLoginRedirectWithCookie() {
    HttpServletResponse res = newResponse();
    when(res.getHeader("Set-Cookie")).thenReturn("GerritAccount=foo");
    return res;
  }
}
