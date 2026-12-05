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

import com.google.gerrit.extensions.common.ApprovalInfo;
import java.time.Instant;
import java.util.Map;
import org.junit.Test;

public class GerritCommentExporterTest {
  @Test
  public void textOfMessageLeavesOutItsHeaderAndCommentCount() {
    assertThat(GerritCommentExporter.textOf("Patch Set 2:\n\n(3 comments)\n\nLooks good."))
        .isEqualTo("Looks good.");
  }

  @Test
  public void textOfMessageLeavesOutItsVotes() {
    assertThat(GerritCommentExporter.textOf("Patch Set 1: Code-Review+2 Verified+1\n\nShip it."))
        .isEqualTo("Ship it.");
  }

  @Test
  public void textOfMessageLeavesOutVotesCopiedToLaterPatchSets() {
    assertThat(
            GerritCommentExporter.textOf(
                "Patch Set 1: Code-Review+2\n\n"
                    + "Copied votes on follow-up patch sets have been updated:\n"
                    + "* Code-Review+2 has been copied to patch set 2 (copy condition:"
                    + " \"is:MIN\").\n\n"
                    + "(1 comment)\n\n"
                    + "Ship it."))
        .isEqualTo("Ship it.");
  }

  @Test
  public void textOfMessageWithOnlyCommentsIsEmpty() {
    assertThat(GerritCommentExporter.textOf("Patch Set 1:\n\n(1 comment)")).isEmpty();
  }

  @Test
  public void textOfMessageKeepsItsParagraphs() {
    assertThat(GerritCommentExporter.textOf("Patch Set 1:\n\nFirst.\n\nSecond."))
        .isEqualTo("First.\n\nSecond.");
  }

  @Test
  public void voteIsChangedWhenItHadAPreviousValue() {
    assertThat(
            GerritCommentExporter.changedVoteOf(
                Map.of("Code-Review", approval(0)), Map.of("Code-Review", approval(2))))
        .hasValue(2);
    assertThat(
            GerritCommentExporter.changedVoteOf(
                Map.of("Code-Review", approval(1)), Map.of("Code-Review", approval(0))))
        .hasValue(0);
  }

  @Test
  public void voteIsNotChangedWhenItsPreviousValueIsNull() {
    assertThat(
            GerritCommentExporter.changedVoteOf(
                Map.of("Code-Review", approval(null)), Map.of("Code-Review", approval(1))))
        .isEmpty();
  }

  @Test
  public void voteIsNotChangedWithoutPreviousVotes() {
    assertThat(GerritCommentExporter.changedVoteOf(null, Map.of("Code-Review", approval(1))))
        .isEmpty();
    assertThat(
            GerritCommentExporter.changedVoteOf(
                Map.of("Verified", approval(0)), Map.of("Code-Review", approval(1))))
        .isEmpty();
  }

  @Test
  public void changedVotesAreFormattedAsByGerrit() {
    assertThat(
            GerritCommentExporter.changedVotesOf(
                Map.of(
                    "Verified", approval(1),
                    "Code-Review", approval(0),
                    "Other", approval(null)),
                Map.of(
                    "Code-Review", approval(2),
                    "Verified", approval(0),
                    "Other", approval(1))))
        .isEqualTo("-Verified Code-Review+2");
  }

  @Test
  public void reviewWithoutChangedVotesHasNoVotes() {
    assertThat(GerritCommentExporter.changedVotesOf(null, Map.of())).isEmpty();
    assertThat(
            GerritCommentExporter.changedVotesOf(
                Map.of("Code-Review", approval(null)), Map.of("Code-Review", approval(1))))
        .isEmpty();
  }

  private static ApprovalInfo approval(Integer value) {
    return new ApprovalInfo(1000001, value, null, null, Instant.EPOCH);
  }
}
