package com.wolfmq.common.domain.offset.checkpoint.store;

import java.util.Map;
import lombok.Data;

/**
 * persistence record of checkpoint.json:
 * deliberately narrow (plain long arrays instead of live accumulators),
 * so the record stays small and parses without knowing the runtime shape
 */
@Data
public class CheckpointRecord {
    /** offsets in shard order: [master, commit, dispatched][shardId] */
    private long[][] shardOffsets;

    private String indexSnapshot;
    private Map<String, String> queueSnapshotMap;
}
