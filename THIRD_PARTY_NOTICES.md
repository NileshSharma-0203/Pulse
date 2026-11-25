# Third-party notices

Pulse is proprietary (see LICENSE). It bundles or depends on the open-source components below; each
remains under its own license. Generated from the resolved Maven runtime classpath (`mvn dependency:list -DincludeScope=runtime`,
licenses read from each artifact POM or its parents) and from `frontend/package-lock.json` (production packages only).
Container base images (Temurin, Node, Postgres, Redis, RabbitMQ, Caddy) are listed in `docs/security/security-audit.md`.

## Backend (Java, 203 artifacts)

| Artifact | Version | License |
|---|---|---|
| ch.qos.logback:logback-classic | 1.6.6 | EPL-2.0; LGPL-2.1-only |
| ch.qos.logback:logback-core | 1.6.6 | EPL-2.0; LGPL-2.1-only |
| com.fasterxml:classmate | 1.8.0 | Apache License, Version 2.0 |
| com.fasterxml.jackson.core:jackson-annotations | 2.21 | The Apache Software License, Version 2.0 |
| com.fasterxml.jackson.core:jackson-core | 2.21.8 | The Apache Software License, Version 2.0 |
| com.fasterxml.jackson.core:jackson-databind | 2.21.8 | The Apache Software License, Version 2.0 |
| com.fasterxml.jackson.datatype:jackson-datatype-jdk8 | 2.21.8 | The Apache Software License, Version 2.0 |
| com.fasterxml.jackson.datatype:jackson-datatype-jsr310 | 2.21.8 | The Apache Software License, Version 2.0 |
| com.fasterxml.jackson.module:jackson-module-parameter-names | 2.21.8 | The Apache Software License, Version 2.0 |
| com.github.stephenc.jcip:jcip-annotations | 1.0-1 | Apache License, Version 2.0 |
| com.nimbusds:content-type | 2.3 | The Apache Software License, Version 2.0 |
| com.nimbusds:lang-tag | 1.7 | The Apache Software License, Version 2.0 |
| com.nimbusds:nimbus-jose-jwt | 10.9.1 | The Apache Software License, Version 2.0 |
| com.nimbusds:oauth2-oidc-sdk | 11.38.2 | Apache License, version 2.0 |
| com.rabbitmq:amqp-client | 5.37.1 | AL 2.0; GPL v2; MPL 2.0 |
| com.squareup.okhttp3:okhttp-jvm | 5.5.1 | The Apache Software License, Version 2.0 |
| com.squareup.okio:okio-jvm | 3.18.1 | The Apache Software License, Version 2.0 |
| com.sun.istack:istack-commons-runtime | 4.1.2 | Eclipse Distribution License - v 1.0 |
| com.zaxxer:HikariCP | 7.1.0 | The Apache Software License, Version 2.0 |
| commons-logging:commons-logging | 1.4.0 | Apache-2.0 |
| io.jsonwebtoken:jjwt-api | 0.13.0 | Apache-2.0 |
| io.jsonwebtoken:jjwt-impl | 0.13.0 | Apache-2.0 |
| io.jsonwebtoken:jjwt-jackson | 0.13.0 | Apache-2.0 |
| io.lettuce:lettuce-core | 7.8.0.RELEASE | MIT |
| io.micrometer:context-propagation | 1.2.1 | The Apache Software License, Version 2.0 |
| io.micrometer:micrometer-commons | 1.18.0 | The Apache Software License, Version 2.0 |
| io.micrometer:micrometer-core | 1.18.0 | The Apache Software License, Version 2.0 |
| io.micrometer:micrometer-jakarta9 | 1.18.0 | The Apache Software License, Version 2.0 |
| io.micrometer:micrometer-observation | 1.18.0 | The Apache Software License, Version 2.0 |
| io.micrometer:micrometer-registry-otlp | 1.18.0 | The Apache Software License, Version 2.0 |
| io.micrometer:micrometer-registry-prometheus | 1.18.0 | The Apache Software License, Version 2.0 |
| io.micrometer:micrometer-tracing | 1.8.0 | The Apache Software License, Version 2.0 |
| io.micrometer:micrometer-tracing-bridge-otel | 1.8.0 | The Apache Software License, Version 2.0 |
| io.netty:netty-buffer | 4.2.20.Final | Apache License, Version 2.0 |
| io.netty:netty-codec | 4.2.20.Final | Apache License, Version 2.0 |
| io.netty:netty-codec-base | 4.2.20.Final | Apache License, Version 2.0 |
| io.netty:netty-codec-compression | 4.2.20.Final | Apache License, Version 2.0 |
| io.netty:netty-codec-dns | 4.2.20.Final | Apache License, Version 2.0 |
| io.netty:netty-codec-marshalling | 4.2.20.Final | Apache License, Version 2.0 |
| io.netty:netty-codec-protobuf | 4.2.20.Final | Apache License, Version 2.0 |
| io.netty:netty-common | 4.2.20.Final | Apache License, Version 2.0 |
| io.netty:netty-handler | 4.2.20.Final | Apache License, Version 2.0 |
| io.netty:netty-resolver | 4.2.20.Final | Apache License, Version 2.0 |
| io.netty:netty-resolver-dns | 4.2.20.Final | Apache License, Version 2.0 |
| io.netty:netty-transport | 4.2.20.Final | Apache License, Version 2.0 |
| io.netty:netty-transport-native-unix-common | 4.2.20.Final | Apache License, Version 2.0 |
| io.opentelemetry:opentelemetry-api | 1.68.0 | The Apache License, Version 2.0 |
| io.opentelemetry:opentelemetry-common | 1.68.0 | The Apache License, Version 2.0 |
| io.opentelemetry:opentelemetry-context | 1.68.0 | The Apache License, Version 2.0 |
| io.opentelemetry:opentelemetry-exporter-common | 1.68.0 | The Apache License, Version 2.0 |
| io.opentelemetry:opentelemetry-exporter-otlp | 1.68.0 | The Apache License, Version 2.0 |
| io.opentelemetry:opentelemetry-exporter-otlp-common | 1.68.0 | The Apache License, Version 2.0 |
| io.opentelemetry:opentelemetry-exporter-sender-okhttp | 1.68.0 | The Apache License, Version 2.0 |
| io.opentelemetry:opentelemetry-extension-trace-propagators | 1.68.0 | The Apache License, Version 2.0 |
| io.opentelemetry:opentelemetry-sdk | 1.68.0 | The Apache License, Version 2.0 |
| io.opentelemetry:opentelemetry-sdk-common | 1.68.0 | The Apache License, Version 2.0 |
| io.opentelemetry:opentelemetry-sdk-logs | 1.68.0 | The Apache License, Version 2.0 |
| io.opentelemetry:opentelemetry-sdk-metrics | 1.68.0 | The Apache License, Version 2.0 |
| io.opentelemetry:opentelemetry-sdk-trace | 1.68.0 | The Apache License, Version 2.0 |
| io.opentelemetry.semconv:opentelemetry-semconv | 1.45.0 | The Apache License, Version 2.0 |
| io.projectreactor:reactor-core | 3.9.0 | Apache License, Version 2.0 |
| io.prometheus:prometheus-metrics-config | 1.10.0 | The Apache Software License, Version 2.0 |
| io.prometheus:prometheus-metrics-core | 1.10.0 | The Apache Software License, Version 2.0 |
| io.prometheus:prometheus-metrics-exposition-formats | 1.10.0 | The Apache Software License, Version 2.0 |
| io.prometheus:prometheus-metrics-exposition-textformats | 1.10.0 | The Apache Software License, Version 2.0 |
| io.prometheus:prometheus-metrics-model | 1.10.0 | The Apache Software License, Version 2.0 |
| io.prometheus:prometheus-metrics-tracer-common | 1.10.0 | The Apache Software License, Version 2.0 |
| io.swagger.core.v3:swagger-annotations | 3.0.0 | Apache License 2.0 |
| io.swagger.core.v3:swagger-core | 3.0.0 | Apache License 2.0 |
| io.swagger.core.v3:swagger-models | 3.0.0 | Apache License 2.0 |
| jakarta.activation:jakarta.activation-api | 2.1.4 | EDL 1.0 |
| jakarta.annotation:jakarta.annotation-api | 3.0.0 | EPL 2.0; GPL2 w/ CPE |
| jakarta.inject:jakarta.inject-api | 2.0.1 | The Apache Software License, Version 2.0 |
| jakarta.mail:jakarta.mail-api | 2.1.5 | EPL 2.0; GPL2 w/ CPE; EDL 1.0 |
| jakarta.persistence:jakarta.persistence-api | 3.2.0 | Eclipse Public License v. 2.0; Eclipse Distribution License v. 1.0 |
| jakarta.transaction:jakarta.transaction-api | 2.0.1 | EPL 2.0; GPL2 w/ CPE |
| jakarta.validation:jakarta.validation-api | 3.1.1 | Apache License 2.0 |
| jakarta.xml.bind:jakarta.xml.bind-api | 4.0.5 | Eclipse Distribution License - v 1.0 |
| net.bytebuddy:byte-buddy | 1.18.17 | Apache License, Version 2.0 |
| net.minidev:accessors-smart | 2.6.1 | The Apache Software License, Version 2.0 |
| net.minidev:json-smart | 2.6.1 | The Apache Software License, Version 2.0 |
| org.antlr:antlr4-runtime | 4.13.2 | BSD-3-Clause |
| org.apache.commons:commons-lang3 | 3.21.0 | Apache-2.0 |
| org.apache.httpcomponents.client5:httpclient5 | 5.6.5 | Apache License, Version 2.0 |
| org.apache.httpcomponents.core5:httpcore5 | 5.4.4 | Apache License, Version 2.0 |
| org.apache.httpcomponents.core5:httpcore5-h2 | 5.4.4 | Apache License, Version 2.0 |
| org.apache.logging.log4j:log4j-api | 2.26.1 | Apache-2.0 |
| org.apache.logging.log4j:log4j-to-slf4j | 2.26.1 | Apache-2.0 |
| org.apache.tomcat.embed:tomcat-embed-core | 11.0.27 | Apache License, Version 2.0 |
| org.apache.tomcat.embed:tomcat-embed-el | 11.0.27 | Apache License, Version 2.0 |
| org.apache.tomcat.embed:tomcat-embed-websocket | 11.0.27 | Apache License, Version 2.0 |
| org.aspectj:aspectjweaver | 1.9.27 | Eclipse Public License - v 2.0 |
| org.checkerframework:checker-qual | 3.55.1 | The MIT License |
| org.eclipse.angus:angus-activation | 2.0.3 | EDL 1.0 |
| org.eclipse.angus:angus-mail | 2.0.5 | EPL 2.0; GPL2 w/ CPE; EDL 1.0 |
| org.flywaydb:flyway-core | 12.11.0 | Apache License, Version 2.0 |
| org.flywaydb:flyway-database-postgresql | 12.11.0 | Apache License, Version 2.0 |
| org.glassfish.jaxb:jaxb-core | 4.0.9 | Eclipse Distribution License - v 1.0 |
| org.glassfish.jaxb:jaxb-runtime | 4.0.9 | Eclipse Distribution License - v 1.0 |
| org.glassfish.jaxb:txw2 | 4.0.9 | Eclipse Distribution License - v 1.0 |
| org.hdrhistogram:HdrHistogram | 2.2.2 | Public Domain, per Creative Commons CC0; BSD-2-Clause |
| org.hibernate.models:hibernate-models | 1.1.2 | Apache License Version 2.0 |
| org.hibernate.orm:hibernate-core | 7.4.15.Final | Apache License, Version 2.0 |
| org.hibernate.validator:hibernate-validator | 9.1.6.Final | Apache License 2.0 |
| org.jboss.logging:jboss-logging | 3.6.3.Final | Apache License 2.0 |
| org.jetbrains:annotations | 17.0.0 | The Apache Software License, Version 2.0 |
| org.jetbrains.kotlin:kotlin-stdlib | 2.4.21 | Apache-2.0 |
| org.jspecify:jspecify | 1.0.1 | The Apache License, Version 2.0 |
| org.ow2.asm:asm | 9.11.1 | BSD-3-Clause |
| org.postgresql:postgresql | 42.7.14 | BSD-2-Clause |
| org.projectlombok:lombok | 1.18.48 | The MIT License |
| org.reactivestreams:reactive-streams | 1.0.4 | MIT-0 |
| org.slf4j:jul-to-slf4j | 2.0.20 | MIT |
| org.slf4j:slf4j-api | 2.0.20 | MIT |
| org.snakeyaml:snakeyaml-engine | 3.0.1 | Apache License, Version 2.0 |
| org.springdoc:springdoc-openapi-starter-common | 3.2.1 | The Apache License, Version 2.0 |
| org.springdoc:springdoc-openapi-starter-webmvc-api | 3.2.1 | The Apache License, Version 2.0 |
| org.springdoc:springdoc-openapi-starter-webmvc-ui | 3.2.1 | The Apache License, Version 2.0 |
| org.springframework:spring-aop | 7.1.0 | Apache License, Version 2.0 |
| org.springframework:spring-aspects | 7.1.0 | Apache License, Version 2.0 |
| org.springframework:spring-beans | 7.1.0 | Apache License, Version 2.0 |
| org.springframework:spring-context | 7.1.0 | Apache License, Version 2.0 |
| org.springframework:spring-context-support | 7.1.0 | Apache License, Version 2.0 |
| org.springframework:spring-core | 7.1.0 | Apache License, Version 2.0 |
| org.springframework:spring-expression | 7.1.0 | Apache License, Version 2.0 |
| org.springframework:spring-jdbc | 7.1.0 | Apache License, Version 2.0 |
| org.springframework:spring-messaging | 7.1.0 | Apache License, Version 2.0 |
| org.springframework:spring-orm | 7.1.0 | Apache License, Version 2.0 |
| org.springframework:spring-oxm | 7.1.0 | Apache License, Version 2.0 |
| org.springframework:spring-tx | 7.1.0 | Apache License, Version 2.0 |
| org.springframework:spring-web | 7.1.0 | Apache License, Version 2.0 |
| org.springframework:spring-webmvc | 7.1.0 | Apache License, Version 2.0 |
| org.springframework.amqp:spring-amqp | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.amqp:spring-rabbit | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-actuator | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-actuator-autoconfigure | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-autoconfigure | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-data-commons | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-data-jpa | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-data-redis | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-flyway | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-health | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-hibernate | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-http-converter | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-jackson | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-jackson2 | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-jdbc | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-jpa | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-mail | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-micrometer-metrics | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-micrometer-observation | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-micrometer-tracing | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-micrometer-tracing-opentelemetry | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-netty | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-opentelemetry | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-persistence | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-rabbitmq | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-security | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-security-oauth2-client | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-servlet | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-sql | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-starter | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-starter-actuator | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-starter-data-jpa | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-starter-data-redis | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-starter-flyway | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-starter-jackson | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-starter-jdbc | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-starter-logging | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-starter-mail | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-starter-micrometer-metrics | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-starter-oauth2-client | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-starter-opentelemetry | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-starter-rabbitmq | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-starter-security | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-starter-tomcat | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-starter-tomcat-runtime | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-starter-validation | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-starter-webmvc | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-tomcat | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-transaction | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-validation | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-web-server | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.boot:spring-boot-webmvc | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.data:spring-data-commons | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.data:spring-data-jpa | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.data:spring-data-keyvalue | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.data:spring-data-redis | 4.2.0 | Apache License, Version 2.0 |
| org.springframework.security:spring-security-config | 7.2.0 | Apache License, Version 2.0 |
| org.springframework.security:spring-security-core | 7.2.0 | Apache License, Version 2.0 |
| org.springframework.security:spring-security-crypto | 7.2.0 | Apache License, Version 2.0 |
| org.springframework.security:spring-security-oauth2-client | 7.2.0 | Apache License, Version 2.0 |
| org.springframework.security:spring-security-oauth2-core | 7.2.0 | Apache License, Version 2.0 |
| org.springframework.security:spring-security-oauth2-jose | 7.2.0 | Apache License, Version 2.0 |
| org.springframework.security:spring-security-web | 7.2.0 | Apache License, Version 2.0 |
| org.webjars:swagger-ui | 5.35.1 | Apache-2.0 |
| org.webjars:webjars-locator-lite | 1.1.5 | MIT |
| org.yaml:snakeyaml | 2.7 | Apache License, Version 2.0 |
| redis.clients.authentication:redis-authx-core | 0.1.1-beta2 | MIT |
| tools.jackson.core:jackson-core | 3.1.8 | The Apache Software License, Version 2.0 |
| tools.jackson.core:jackson-databind | 3.1.8 | The Apache Software License, Version 2.0 |
| tools.jackson.dataformat:jackson-dataformat-yaml | 3.1.8 | The Apache Software License, Version 2.0 |

## Frontend (npm production dependencies, 131 packages)

| Package | Version | License |
|---|---|---|
| @babel/runtime | 7.29.15 | MIT |
| @emnapi/runtime | 1.11.3 | MIT |
| @hookform/resolvers | 5.1.1 | MIT |
| @img/colour | 1.1.0 | MIT |
| @img/sharp-darwin-arm64 | 0.35.5 | Apache-2.0 |
| @img/sharp-darwin-x64 | 0.35.5 | Apache-2.0 |
| @img/sharp-freebsd-wasm32 | 0.35.5 | Apache-2.0 |
| @img/sharp-libvips-darwin-arm64 | 1.3.4 | LGPL-3.0-or-later |
| @img/sharp-libvips-darwin-x64 | 1.3.4 | LGPL-3.0-or-later |
| @img/sharp-libvips-linux-arm | 1.3.4 | LGPL-3.0-or-later |
| @img/sharp-libvips-linux-arm64 | 1.3.4 | LGPL-3.0-or-later |
| @img/sharp-libvips-linux-ppc64 | 1.3.4 | LGPL-3.0-or-later |
| @img/sharp-libvips-linux-riscv64 | 1.3.4 | LGPL-3.0-or-later |
| @img/sharp-libvips-linux-s390x | 1.3.4 | LGPL-3.0-or-later |
| @img/sharp-libvips-linux-x64 | 1.3.4 | LGPL-3.0-or-later |
| @img/sharp-libvips-linuxmusl-arm64 | 1.3.4 | LGPL-3.0-or-later |
| @img/sharp-libvips-linuxmusl-x64 | 1.3.4 | LGPL-3.0-or-later |
| @img/sharp-linux-arm | 0.35.5 | Apache-2.0 |
| @img/sharp-linux-arm64 | 0.35.5 | Apache-2.0 |
| @img/sharp-linux-ppc64 | 0.35.5 | Apache-2.0 |
| @img/sharp-linux-riscv64 | 0.35.5 | Apache-2.0 |
| @img/sharp-linux-s390x | 0.35.5 | Apache-2.0 |
| @img/sharp-linux-x64 | 0.35.5 | Apache-2.0 |
| @img/sharp-linuxmusl-arm64 | 0.35.5 | Apache-2.0 |
| @img/sharp-linuxmusl-x64 | 0.35.5 | Apache-2.0 |
| @img/sharp-wasm32 | 0.35.5 | Apache-2.0 AND LGPL-3.0-or-later AND MIT |
| @img/sharp-webcontainers-wasm32 | 0.35.5 | Apache-2.0 |
| @img/sharp-win32-arm64 | 0.35.5 | Apache-2.0 AND LGPL-3.0-or-later |
| @img/sharp-win32-ia32 | 0.35.5 | Apache-2.0 AND LGPL-3.0-or-later |
| @img/sharp-win32-x64 | 0.35.5 | Apache-2.0 AND LGPL-3.0-or-later |
| @next/env | 15.5.29 | MIT |
| @next/swc-darwin-arm64 | 15.5.29 | MIT |
| @next/swc-darwin-x64 | 15.5.29 | MIT |
| @next/swc-linux-arm64-gnu | 15.5.29 | MIT |
| @next/swc-linux-arm64-musl | 15.5.29 | MIT |
| @next/swc-linux-x64-gnu | 15.5.29 | MIT |
| @next/swc-linux-x64-musl | 15.5.29 | MIT |
| @next/swc-win32-arm64-msvc | 15.5.29 | MIT |
| @next/swc-win32-x64-msvc | 15.5.29 | MIT |
| @standard-schema/utils | 0.3.0 | MIT |
| @swc/helpers | 0.5.15 | Apache-2.0 |
| @tanstack/query-core | 5.90.2 | MIT |
| @tanstack/react-query | 5.90.2 | MIT |
| @types/d3-array | 3.2.2 | MIT |
| @types/d3-color | 3.1.3 | MIT |
| @types/d3-ease | 3.0.2 | MIT |
| @types/d3-interpolate | 3.0.4 | MIT |
| @types/d3-path | 3.1.1 | MIT |
| @types/d3-scale | 4.0.9 | MIT |
| @types/d3-shape | 3.2.0 | MIT |
| @types/d3-time | 3.0.4 | MIT |
| @types/d3-timer | 3.0.2 | MIT |
| ansi-regex | 5.0.1 | MIT |
| ansi-styles | 4.3.0 | MIT |
| camelcase | 5.3.1 | MIT |
| caniuse-lite | 1.0.30001828 | CC-BY-4.0 |
| client-only | 0.0.1 | MIT |
| cliui | 6.0.0 | ISC |
| clsx | 2.1.1 | MIT |
| color-convert | 2.0.1 | MIT |
| color-name | 1.1.4 | MIT |
| csstype | 3.2.4 | MIT |
| d3-array | 3.2.5 | ISC |
| d3-color | 3.1.1 | ISC |
| d3-ease | 3.0.2 | BSD-3-Clause |
| d3-format | 3.1.3 | ISC |
| d3-interpolate | 3.0.2 | ISC |
| d3-path | 3.1.1 | ISC |
| d3-scale | 4.0.3 | ISC |
| d3-shape | 3.2.1 | ISC |
| d3-time | 3.1.1 | ISC |
| d3-time-format | 4.1.1 | ISC |
| d3-timer | 3.0.2 | ISC |
| decamelize | 1.2.0 | MIT |
| decimal.js-light | 2.5.1 | MIT |
| detect-libc | 2.1.2 | Apache-2.0 |
| dijkstrajs | 1.0.3 | MIT |
| dom-helpers | 5.2.1 | MIT |
| emoji-regex | 8.0.0 | MIT |
| eventemitter3 | 4.0.7 | MIT |
| fast-equals | 5.4.5 | MIT |
| find-up | 4.1.0 | MIT |
| get-caller-file | 2.0.5 | ISC |
| internmap | 2.0.3 | ISC |
| is-fullwidth-code-point | 3.0.0 | MIT |
| js-tokens | 4.0.0 | MIT |
| locate-path | 5.0.0 | MIT |
| lodash | 4.18.1 | MIT |
| loose-envify | 1.4.0 | MIT |
| lucide-react | 0.468.0 | ISC |
| nanoid | 3.3.20 | MIT |
| next | 15.5.29 | MIT |
| object-assign | 4.1.1 | MIT |
| p-limit | 2.3.0 | MIT |
| p-locate | 4.1.0 | MIT |
| p-try | 2.2.0 | MIT |
| path-exists | 4.0.0 | MIT |
| picocolors | 1.1.1 | ISC |
| pngjs | 5.0.0 | MIT |
| postcss | 8.5.33 | MIT |
| prop-types | 15.8.1 | MIT |
| qrcode | 1.5.4 | MIT |
| react | 19.3.1 | MIT |
| react-dom | 19.3.1 | MIT |
| react-hook-form | 7.62.0 | MIT |
| react-is | 16.13.1 | MIT |
| react-is | 18.3.1 | MIT |
| react-smooth | 4.0.4 | MIT |
| react-transition-group | 4.4.5 | BSD-3-Clause |
| recharts | 2.15.4 | MIT |
| recharts-scale | 0.4.5 | MIT |
| require-directory | 2.1.1 | MIT |
| require-main-filename | 2.0.0 | ISC |
| scheduler | 0.28.0 | MIT |
| semver | 7.8.6 | ISC |
| set-blocking | 2.0.0 | ISC |
| sharp | 0.35.5 | Apache-2.0 |
| source-map-js | 1.2.4 | BSD-3-Clause |
| string-width | 4.2.3 | MIT |
| strip-ansi | 6.0.1 | MIT |
| styled-jsx | 5.1.6 | MIT |
| tailwind-merge | 2.6.0 | MIT |
| tiny-invariant | 1.3.3 | MIT |
| tslib | 2.9.1 | 0BSD |
| victory-vendor | 36.9.2 | MIT AND ISC |
| which-module | 2.0.1 | ISC |
| wrap-ansi | 6.2.0 | MIT |
| y18n | 4.0.3 | ISC |
| yargs | 15.4.1 | MIT |
| yargs-parser | 18.1.3 | ISC |
| zod | 4.6.7 | MIT |

## License summary

- Apache License, Version 2.0: 106
- MIT: 80
- The Apache Software License, Version 2.0: 34
- Apache-2.0: 24
- ISC: 21
- The Apache License, Version 2.0: 18
- LGPL-3.0-or-later: 10
- Apache License 2.0: 6
- Eclipse Distribution License - v 1.0: 5
- BSD-3-Clause: 5
- Apache-2.0 AND LGPL-3.0-or-later: 3
- EPL-2.0; LGPL-2.1-only: 2
- EPL 2.0; GPL2 w/ CPE: 2
- EPL 2.0; GPL2 w/ CPE; EDL 1.0: 2
- EDL 1.0: 2
- The MIT License: 2
- Apache License, version 2.0: 1
- Eclipse Public License v. 2.0; Eclipse Distribution License v. 1.0: 1
- Apache License Version 2.0: 1
- Eclipse Public License - v 2.0: 1
- AL 2.0; GPL v2; MPL 2.0: 1
- MIT-0: 1
- BSD-2-Clause: 1
- Public Domain, per Creative Commons CC0; BSD-2-Clause: 1
- Apache-2.0 AND LGPL-3.0-or-later AND MIT: 1
- CC-BY-4.0: 1
- 0BSD: 1
- MIT AND ISC: 1

## Notes for legal review (not legal advice)
- Multi-licensed Java artifacts (logback EPL-2.0/LGPL-2.1; RabbitMQ client AL-2.0/GPL-2/MPL-2.0; Jakarta/Angus EPL-2.0/GPL-2 with Classpath Exception) are used under their permissive option, unmodified, as separate jars.
- `@img/sharp-libvips-*` (LGPL-3.0-or-later) are optional, platform-specific, dynamically loaded binaries pulled in by Next.js image optimisation (`sharp`); only the one matching the build platform is installed. They are unmodified. If you redistribute the frontend image, keep this notice and make the libvips source available as LGPL requires.
- This list covers application dependencies. OS packages inside the base images have their own licenses; see the SBOMs produced by `make security` (CycloneDX).
