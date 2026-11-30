package com.wolfmq.common.config.env;

import lombok.Getter;

/**
 * resource posture of the running server: how much machine the process is
 * allowed to consume. selects a configuration profile, e.g. the
 * {@code Develop}/{@code Production} presets.
 *
 * <ul>
 *   <li>{@code EMBEDDED}: runs beside the application, minimal footprint</li>
 *   <li>{@code DEVELOP}: laptop scale, small files, few threads, short retention
 *       (also covers test and demo deployments)</li>
 *   <li>{@code PRODUCTION}: dedicated machine, full sizing, durability first
 *       (chaos deployments add fault-injection switches on top of it)</li>
 *   <li>{@code BENCHMARK}: dedicated machine, full sizing, throughput first</li>
 *   <li>{@code DOCKER}: quota aware, self-tunes to cgroup cpu/memory limits</li>
 * </ul>
 */
@Getter
public enum Environment {
    EMBEDDED("embedded"),
    DEVELOP("develop"),
    PRODUCTION("production"),
    DOCKER("docker"),

    BENCHMARK("benchmark"),
    ;

    private final String name;

    Environment(String name) {
        this.name = name;
    }

    public static Environment of(String name) {
        for (Environment env : values()) {
            if (env.name.equalsIgnoreCase(name)) {
                return env;
            }
        }

        throw new IllegalArgumentException(
            "unknown environment: " + name + ", valid: embedded, develop, production, docker, benchmark"
        );
    }
}
