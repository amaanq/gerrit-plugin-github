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

import static com.google.common.truth.Truth.assertThat;

import java.util.List;
import java.util.Optional;
import org.junit.Test;

public class CiConfigTest {
  private static final CiConfig CI = withProtectedPath(".github");

  private static CiConfig withProtectedPath(String path) {
    return new CiConfig(
        "o/r",
        "c",
        "Verified",
        Optional.empty(),
        "Code-Review",
        1,
        List.of(path),
        Optional.empty(),
        1);
  }

  @Test
  public void protectedPathsMatchWholeSegments() {
    assertThat(CI.protectedPathOf(List.of(".githubfoo/x"))).isEmpty();
    assertThat(CI.protectedPathOf(List.of(".github/ci.yml"))).hasValue(".github/ci.yml");
  }

  @Test
  public void protectedPathsIgnoreLeadingAndTrailingSlashes() {
    assertThat(withProtectedPath("/.github/").protectedPathOf(List.of(".github/ci.yml")))
        .hasValue(".github/ci.yml");
    assertThat(withProtectedPath("/").protectedPathOf(List.of("a.txt"))).isEmpty();
  }

  @Test
  public void protectedApprovalIsTheProtectedVote() {
    CiConfig ci =
        new CiConfig(
            "o/r",
            "c",
            "Verified",
            Optional.empty(),
            "Code-Review",
            1,
            List.of(".github"),
            Optional.of("CI-Review"),
            2);

    assertThat(ci.protectedApproval()).isEqualTo("CI-Review+2");
  }

  @Test
  public void protectedApprovalFallsBackToVotingTheLabelByHand() {
    assertThat(CI.protectedApproval()).isEqualTo("Verified+1");
  }
}
