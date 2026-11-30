package com.wolfmq.common.config.env;

import lombok.Getter;

/**
 * deployment stage of the running server: development or production tuning.
 * selects a configuration profile, e.g. the {@code Develop}/{@code Production} presets.
 */
@Getter
public enum Environment {
    DEVELOP("Develop"),
    PRODUCTION("Production"),
    ;

    private final String name;

    Environment(String name) {
        this.name = name;
    }
}
