package com.wolfmq.common.config.env;

import lombok.Getter;

/**
 * role of the server in its replica group.
 * selects a configuration profile, e.g. the {@code Master}/{@code Slave} presets.
 */
@Getter
public enum ServerRole {
    STANDALONE("standalone"),
    MASTER("master"),
    SLAVE("slave"),
    BACKUP("backup")
    ;

    private final String name;

    ServerRole(String name) {
        this.name = name;
    }

    public static ServerRole of(String name) {
        for (ServerRole role : values()) {
            if (role.name.equalsIgnoreCase(name)) {
                return role;
            }
        }

        throw new IllegalArgumentException(
            "unknown role: " + name + ", valid: standalone, master, slave, backup"
        );
    }
}
