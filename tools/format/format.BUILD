load("@aspect_rules_lint//format:defs.bzl", "format_multirun")
load("@rules_java//java:java_binary.bzl", "java_binary")

java_binary(
    name = "google-java-format",
    jvm_flags = [
        "--add-exports=jdk.compiler/com.sun.tools.javac.%s=ALL-UNNAMED" % p
        for p in [
            "api",
            "code",
            "file",
            "parser",
            "tree",
            "util",
        ]
    ],
    main_class = "com.google.googlejavaformat.java.Main",
    runtime_deps = ["@google_java_format//jar"],
)

format_multirun(
    name = "format",
    java = ":google-java-format",
    starlark = "@buildifier_prebuilt//:buildifier",
    visibility = ["//visibility:public"],
)
