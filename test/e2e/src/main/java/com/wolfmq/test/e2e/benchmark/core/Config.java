package com.wolfmq.test.e2e.benchmark.core;

import java.io.Serializable;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Config implements Serializable {
    @Builder.Default
    private int concurrency = 100;
    @Builder.Default
    private int requestNumber = 10000;

    @Builder.Default
    private int duration = 1;
    @Builder.Default
    private int timeout = 1000;

    @Builder.Default
    private int topicNumber = 100;
    @Builder.Default
    private int groupNumber = 100;

    @Builder.Default
    private int messageSize = 1024;
}
