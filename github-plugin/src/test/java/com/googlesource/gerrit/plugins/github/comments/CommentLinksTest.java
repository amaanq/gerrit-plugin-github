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

package com.googlesource.gerrit.plugins.github.comments;

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.gerrit.entities.Change;
import com.google.gerrit.entities.Project;
import com.google.gerrit.server.git.GitRepositoryManager;
import java.time.Instant;
import java.time.ZoneOffset;
import org.eclipse.jgit.internal.storage.dfs.DfsRepositoryDescription;
import org.eclipse.jgit.internal.storage.dfs.InMemoryRepository;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.revwalk.RevWalk;
import org.junit.Before;
import org.junit.Test;

public class CommentLinksTest {
  private static final Project.NameKey PROJECT = Project.nameKey("owner/name");
  private static final Change.Id CHANGE = Change.id(42);
  private static final Change.Id OTHER_CHANGE = Change.id(43);

  private InMemoryRepository repo;
  private CommentLinks commentLinks;

  @Before
  public void setUp() throws Exception {
    repo = new InMemoryRepository(new DfsRepositoryDescription("owner/name"));
    GitRepositoryManager repoManager = mock(GitRepositoryManager.class);
    when(repoManager.openRepository(PROJECT)).thenReturn(repo);
    PersonIdent ident =
        new PersonIdent("Gerrit", "gerrit@example.com", Instant.EPOCH, ZoneOffset.UTC);
    commentLinks = new CommentLinks(repoManager, () -> ident);
  }

  @Test
  public void changeWithoutLinksHasNone() throws Exception {
    ChangeCommentLinks links = commentLinks.read(PROJECT, CHANGE);

    assertThat(links.gitHubIdOf("uuid")).isEmpty();
    assertThat(repo.exactRef(CommentLinks.REF)).isNull();
  }

  @Test
  public void linksAreReadBack() throws Exception {
    commentLinks.update(PROJECT, CHANGE, links -> links.link("uuid", 123L));

    ChangeCommentLinks links = commentLinks.read(PROJECT, CHANGE);

    assertThat(links.gitHubIdOf("uuid")).hasValue(123L);
    assertThat(links.gerritUuidOf(123L)).hasValue("uuid");
  }

  @Test
  public void linksOfChangesAreKeptApart() throws Exception {
    commentLinks.update(PROJECT, CHANGE, links -> links.link("uuid", 123L));
    commentLinks.update(PROJECT, OTHER_CHANGE, links -> links.link("other-uuid", 456L));

    assertThat(commentLinks.read(PROJECT, CHANGE).gitHubIdOf("uuid")).hasValue(123L);
    assertThat(commentLinks.read(PROJECT, CHANGE).gerritUuidOf(456L)).isEmpty();
    assertThat(commentLinks.read(PROJECT, OTHER_CHANGE).gitHubIdOf("other-uuid")).hasValue(456L);
  }

  @Test
  public void updatesAddToExistingLinks() throws Exception {
    commentLinks.update(PROJECT, CHANGE, links -> links.link("uuid", 123L));
    commentLinks.update(PROJECT, CHANGE, links -> links.link("other-uuid", 456L));

    ChangeCommentLinks links = commentLinks.read(PROJECT, CHANGE);
    assertThat(links.gitHubIdOf("uuid")).hasValue(123L);
    assertThat(links.gitHubIdOf("other-uuid")).hasValue(456L);
  }

  @Test
  public void voteReviewsAreReadBackAndRemoved() throws Exception {
    commentLinks.update(PROJECT, CHANGE, links -> links.setVoteReview(1000001, 789L));

    assertThat(commentLinks.read(PROJECT, CHANGE).voteReviewOf(1000001)).hasValue(789L);

    commentLinks.update(PROJECT, CHANGE, links -> links.removeVoteReview(1000001));

    assertThat(commentLinks.read(PROJECT, CHANGE).voteReviewOf(1000001)).isEmpty();
  }

  @Test
  public void eachUpdateIsACommitOnTopOfThePreviousOne() throws Exception {
    commentLinks.update(PROJECT, CHANGE, links -> links.link("uuid", 123L));
    ObjectId first = repo.exactRef(CommentLinks.REF).getObjectId();
    commentLinks.update(PROJECT, CHANGE, links -> links.link("other-uuid", 456L));

    try (RevWalk walk = new RevWalk(repo)) {
      assertThat(walk.parseCommit(repo.exactRef(CommentLinks.REF).getObjectId()).getParent(0))
          .isEqualTo(first);
    }
  }
}
