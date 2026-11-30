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
    EMBEDDED("Embedded"),
    DEVELOP("Develop"),
    PRODUCTION("Production"),
    DOCKER("Docker"),

    BENCHMARK("Benchmark"),
    ;

    private final String name;

    Environment(String name) {
        this.name = name;
    }
}
