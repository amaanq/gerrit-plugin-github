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

/**
 * The parts of the payload of an event that are common to all events, for the events whose payload
 * is parsed as plain JSON, as github-api does not support them or what is used of them.
 */
class JsonPayload {
  static class User {
    String login;
    String type;
  }

  static class PullRequest {
    int number;
  }

  static class Repository {
    String fullName;
  }

  /** The changes of an edit. */
  static class Changes {
    static class Change {
      String from;
    }

    Change body;
  }

  String action;
  Repository repository;
  User sender;
}
