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

import com.google.gerrit.extensions.common.ApprovalInfo;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.Test;

public class CiTriggerTest {
  private static final CiConfig CI =
      new CiConfig(
          "owner/ci", "Required Checks", "Verified", Optional.empty(), "Code-Review", 1, List.of());

  private static Map<String, ApprovalInfo> votes(Integer value) {
    return Map.of("Code-Review", new ApprovalInfo(1, value, null, null, (Instant) null));
  }

  @Test
  public void firstApprovalTriggers() {
    assertThat(CiTrigger.raisedToTrigger(CI, votes(0), votes(1))).isTrue();
    assertThat(CiTrigger.raisedToTrigger(CI, votes(-1), votes(2))).isTrue();
  }

  @Test
  public void reviewThatKeepsAnApprovalDoesNotTrigger() {
    assertThat(CiTrigger.raisedToTrigger(CI, votes(null), votes(1))).isFalse();
    assertThat(CiTrigger.raisedToTrigger(CI, null, votes(1))).isFalse();
  }

  @Test
  public void raisingAnApprovalDoesNotTrigger() {
    assertThat(CiTrigger.raisedToTrigger(CI, votes(1), votes(2))).isFalse();
  }
}
