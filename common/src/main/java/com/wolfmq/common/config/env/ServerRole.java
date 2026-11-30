package com.wolfmq.common.config.env;

import lombok.Getter;

/**
 * role of the server in its replica group.
 * selects a configuration profile, e.g. the {@code Master}/{@code Slave} presets.
 */
@Getter
public enum ServerRole {
    MASTER("Master"),
    REPLICA("Replica"),
    ;

    private final String name;

    ServerRole(String name) {
        this.name = name;
    }
}
