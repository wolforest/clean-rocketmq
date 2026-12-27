package com.wolfmq.store.server.ha.core.monitor;

import com.wolfmq.store.server.ha.core.connection.ConnectionState;
import java.io.Serializable;
import java.util.concurrent.CompletableFuture;
import lombok.Getter;

@Getter
public class StateRequest implements Serializable {
    private final CompletableFuture<Boolean> requestFuture = new CompletableFuture<>();
    private final ConnectionState expectState;
    private final String remoteAddr;
    private final boolean notifyWhenShutdown;

    public StateRequest(ConnectionState expectState, String remoteAddr, boolean notifyWhenShutdown) {
        this.expectState = expectState;
        this.remoteAddr = remoteAddr;
        this.notifyWhenShutdown = notifyWhenShutdown;
    }

}
