package com.wolfmq.common.monitor.telemetry;

import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;
import lombok.Getter;

@Getter
public final class Labels implements Serializable {
    private final static Labels EMPTY = new Labels(Map.of());

    private final Map<String, String> map;

    public static Labels of(String... kvs) {
        if (kvs == null || kvs.length == 0) {
            return EMPTY;
        }

        if (kvs.length % 2 != 0) {
            throw new IllegalArgumentException("kvs must be even");
        }

        Labels labels = new Labels();
        for (int i = 0; i < kvs.length; i += 2) {
            labels.put(
                kvs[i],
                kvs[i + 1]
            );
        }

        return labels;
    }

    public Labels() {
        this.map = new HashMap<>();
    }

    public Labels(Map<String, String> map) {
        this.map = map;
    }

    public void put(String key, String value) {
        map.put(key, value);
    }

    public String get(String key) {
        return map.get(key);
    }

}
