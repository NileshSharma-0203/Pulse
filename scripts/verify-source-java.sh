#!/usr/bin/env bash
# JDK-only source parser and isolated pure-logic smoke tests; not a Spring/Maven build.
set -euo pipefail
cd "$(dirname "$0")/.."
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/org/springframework/stereotype" "$work/org/springframework/boot/context/properties" "$work/classes"
printf 'package org.springframework.stereotype; public @interface Component {}\n' > "$work/org/springframework/stereotype/Component.java"
printf 'package org.springframework.boot.context.properties; public @interface ConfigurationProperties { String prefix(); }\n' > "$work/org/springframework/boot/context/properties/ConfigurationProperties.java"
java tests/local-smoke/ParseJava.java backend/src
javac -d "$work/classes" "$work/org/springframework/stereotype/Component.java" "$work/org/springframework/boot/context/properties/ConfigurationProperties.java" \
  backend/src/main/java/dev/pulse/config/PulseProperties.java backend/src/main/java/dev/pulse/security/SsrfGuard.java \
  backend/src/test/java/dev/pulse/TestProps.java backend/src/main/java/dev/pulse/analytics/LatencyHistogram.java \
  backend/src/main/java/dev/pulse/monitor/MonitorStatus.java backend/src/main/java/dev/pulse/incident/MonitorStateMachine.java tests/local-smoke/Smoke.java
java -cp "$work/classes" Smoke
