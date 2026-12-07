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

package com.googlesource.gerrit.plugins.github.opengraph;

import com.google.gerrit.entities.Change;
import com.google.gerrit.entities.Project;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.googlesource.gerrit.plugins.github.git.PullRequestLinks;
import java.io.IOException;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.sunbird.opengraph.api.Preview;
import tools.sunbird.opengraph.api.PreviewContributor;

/** Links the pull request that a change was imported from in its link preview. */
@Singleton
class PullRequestPreview implements PreviewContributor {
  private static final Logger LOG = LoggerFactory.getLogger(PullRequestPreview.class);

  private final PullRequestLinks pullRequestLinks;

  @Inject
  PullRequestPreview(PullRequestLinks pullRequestLinks) {
    this.pullRequestLinks = pullRequestLinks;
  }

  @Override
  public void contribute(Preview preview) {
    Optional<String> url;
    try {
      url =
          pullRequestLinks.pullRequestUrlOf(
              Project.nameKey(preview.project()), Change.id(preview.change()));
    } catch (IOException e) {
      LOG.warn("Cannot read the pull request of change {}", preview.change(), e);
      return;
    }
    url.ifPresent(link -> preview.addLink("Visit GitHub PR", link));
  }
}
