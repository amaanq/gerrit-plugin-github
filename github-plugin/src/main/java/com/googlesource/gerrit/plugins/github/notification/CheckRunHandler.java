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

package com.googlesource.gerrit.plugins.github.notification;

import com.google.inject.Inject;
import com.googlesource.gerrit.plugins.github.ci.CiVerdicts;
import java.io.IOException;
import org.kohsuke.github.GHCheckRun;
import org.kohsuke.github.GHEventPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Handles completed check run webhooks and records their results on Gerrit patch sets. */
class CheckRunHandler implements WebhookEventHandler<GHEventPayload.CheckRun> {
  private static final Logger LOG = LoggerFactory.getLogger(CheckRunHandler.class);

  private final CiVerdicts verdicts;

  @Inject
  CheckRunHandler(CiVerdicts verdicts) {
    this.verdicts = verdicts;
  }

  @Override
  public boolean doAction(GHEventPayload.CheckRun payload) throws IOException {
    GHCheckRun run = payload.getCheckRun();
    if (!"completed".equals(payload.getAction())
        || run.getCheckSuite() == null
        || run.getConclusion() == null) {
      return true;
    }
    String repository = payload.getRepository().getFullName();
    String branch = run.getCheckSuite().getHeadBranch();
    try {
      verdicts.record(
          repository,
          branch,
          run.getName(),
          run.getHeadSha(),
          run.getConclusion(),
          run.getHtmlUrl() == null ? "" : run.getHtmlUrl().toString());
      return true;
    } catch (Exception e) {
      LOG.error("Cannot vote on check run {} on {} of {}", run.getName(), branch, repository, e);
      return false;
    }
  }

  @Override
  public Class<GHEventPayload.CheckRun> getPayloadType() {
    return GHEventPayload.CheckRun.class;
  }
}
