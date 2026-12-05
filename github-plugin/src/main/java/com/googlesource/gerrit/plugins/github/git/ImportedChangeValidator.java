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

package com.googlesource.gerrit.plugins.github.git;

import com.google.common.collect.ImmutableList;
import com.google.gerrit.common.FooterConstants;
import com.google.gerrit.entities.Change;
import com.google.gerrit.entities.Project;
import com.google.gerrit.server.events.CommitReceivedEvent;
import com.google.gerrit.server.git.validators.CommitValidationException;
import com.google.gerrit.server.git.validators.CommitValidationListener;
import com.google.gerrit.server.git.validators.CommitValidationMessage;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.googlesource.gerrit.plugins.github.BotMessages;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Rejects new patch sets pushed on Gerrit to changes imported from a pull request.
 *
 * <p>The code of such a change comes from its pull request on GitHub and is imported from there.
 * Nothing takes a patch set pushed on Gerrit back to the pull request, so it would only diverge
 * from it; the author is asked to push to the pull request instead.
 *
 * <p>Patch sets inserted by the import itself and by submitting a change do not run commit
 * validation, so this leaves them alone.
 */
@Singleton
public class ImportedChangeValidator implements CommitValidationListener {
  private static final Logger LOG = LoggerFactory.getLogger(ImportedChangeValidator.class);

  private final PullRequestLinks pullRequestLinks;

  @Inject
  ImportedChangeValidator(PullRequestLinks pullRequestLinks) {
    this.pullRequestLinks = pullRequestLinks;
  }

  @Override
  public List<CommitValidationMessage> onCommitReceived(CommitReceivedEvent event)
      throws CommitValidationException {
    List<String> changeIds = event.commit.getFooterLines(FooterConstants.CHANGE_ID);
    if (changeIds.isEmpty()) {
      return ImmutableList.of();
    }
    Change.Key changeKey = Change.key(changeIds.get(changeIds.size() - 1).trim());
    Project.NameKey project = event.getProjectNameKey();

    Optional<String> pullRequestUrl;
    try {
      pullRequestUrl = pullRequestLinks.importedPullRequestUrlOf(project, changeKey);
    } catch (IOException e) {
      // Let the push through rather than block it if the change cannot be read.
      LOG.warn(
          "Cannot tell whether {} in {} is imported from a pull request", changeKey, project, e);
      return ImmutableList.of();
    }

    if (pullRequestUrl.isPresent()) {
      throw new CommitValidationException(
          String.format(BotMessages.IMPORTED_CHANGE_REJECTED, pullRequestUrl.get()));
    }
    return ImmutableList.of();
  }
}
