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

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.gerrit.entities.Change;
import com.google.gerrit.entities.Project;
import com.google.gerrit.server.events.CommitReceivedEvent;
import com.google.gerrit.server.git.validators.CommitValidationException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.eclipse.jgit.internal.storage.dfs.DfsRepositoryDescription;
import org.eclipse.jgit.internal.storage.dfs.InMemoryRepository;
import org.eclipse.jgit.lib.CommitBuilder;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectInserter;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.TreeFormatter;
import org.eclipse.jgit.revwalk.RevWalk;
import org.junit.Test;

public class ImportedChangeValidatorTest {
  private static final Project.NameKey PROJECT = Project.nameKey("owner/name");
  private static final Change.Key CHANGE_KEY =
      Change.key("I0123456789abcdef0123456789abcdef01234567");
  private static final String PULL_REQUEST = "https://github.com/owner/name/pull/21";

  private final InMemoryRepository repo =
      new InMemoryRepository(new DfsRepositoryDescription("owner/name"));

  @Test
  public void rejectsPatchSetOnChangeImportedFromPullRequest() throws Exception {
    PullRequestLinks links = mock(PullRequestLinks.class);
    when(links.importedPullRequestUrlOf(PROJECT, CHANGE_KEY)).thenReturn(Optional.of(PULL_REQUEST));

    CommitReceivedEvent event = event("Add a thing\n\nChange-Id: " + CHANGE_KEY + "\n");

    CommitValidationException thrown =
        assertThrows(
            CommitValidationException.class,
            () -> new ImportedChangeValidator(links).onCommitReceived(event));
    assertThat(thrown).hasMessageThat().contains(PULL_REQUEST);
  }

  @Test
  public void allowsPatchSetOnChangeThatIsNotImported() throws Exception {
    PullRequestLinks links = mock(PullRequestLinks.class);
    when(links.importedPullRequestUrlOf(PROJECT, CHANGE_KEY)).thenReturn(Optional.empty());

    CommitReceivedEvent event = event("Add a thing\n\nChange-Id: " + CHANGE_KEY + "\n");

    assertThat(new ImportedChangeValidator(links).onCommitReceived(event)).isEmpty();
  }

  @Test
  public void allowsCommitWithoutChangeIdWithoutLookingUpTheChange() throws Exception {
    PullRequestLinks links = mock(PullRequestLinks.class);

    CommitReceivedEvent event = event("Add a thing\n");

    assertThat(new ImportedChangeValidator(links).onCommitReceived(event)).isEmpty();
    verify(links, never()).importedPullRequestUrlOf(any(), any());
  }

  private CommitReceivedEvent event(String message) throws Exception {
    PersonIdent ident =
        new PersonIdent("Author", "author@example.com", Instant.EPOCH, ZoneOffset.UTC);
    ObjectId commitId;
    try (ObjectInserter inserter = repo.newObjectInserter()) {
      CommitBuilder commit = new CommitBuilder();
      commit.setTreeId(inserter.insert(new TreeFormatter()));
      commit.setAuthor(ident);
      commit.setCommitter(ident);
      commit.setMessage(message);
      commitId = inserter.insert(commit);
      inserter.flush();
    }
    CommitReceivedEvent event = new CommitReceivedEvent();
    event.project = Project.builder(PROJECT).build();
    try (RevWalk revWalk = new RevWalk(repo)) {
      event.commit = revWalk.parseCommit(commitId);
    }
    return event;
  }
}
