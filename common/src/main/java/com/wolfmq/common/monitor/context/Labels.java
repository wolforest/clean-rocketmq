package com.wolfmq.common.monitor.context;

import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;
import lombok.Getter;

@Getter
public final class Labels implements Serializable {
    private final static Labels EMPTY = new Labels(Map.of());

    private final Map<String, String> map;

    public static Labels of(String... kvs) {
        Labels labels = new Labels();
        labels.putPairs(kvs);

        return labels;
    }

    public Labels() {
        this.map = new HashMap<>();
    }

    public Labels(Map<String, String> map) {
        this.map = map;
    }

    public void putPairs(String... kvs) {
        if (kvs == null || kvs.length == 0) {
            return;
        }

        if (kvs.length % 2 != 0) {
            throw new IllegalArgumentException("kvs must be even");
        }

        for (int i = 0; i < kvs.length; i += 2) {
            put(
                kvs[i],
                kvs[i + 1]
            );
        }
    }

    public void put(String key, String value) {
        map.put(key, value);
    }

    public String get(String key) {
        return map.get(key);
    }

}
