package com.wolfmq.store.server.bootstrap;

import cn.coderule.common.arch.component.Lifecycle;
import cn.coderule.common.concurrent.thread.ServiceThread;

public class WarmupService extends ServiceThread implements Lifecycle {
    @Override
    public String getServiceName() {
        return WarmupService.class.getSimpleName();
    }

    @Override
    public void run() {

    }
}
