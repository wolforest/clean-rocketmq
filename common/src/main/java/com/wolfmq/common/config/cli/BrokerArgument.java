package com.wolfmq.common.config.cli;

import com.wolfmq.common.server.registry.RegistryUtils;
import java.io.File;
import java.io.Serializable;
import java.net.URL;
import lombok.Data;
import picocli.CommandLine.Option;
import cn.coderule.common.util.lang.string.StringUtil;
import cn.coderule.common.util.lang.bean.BeanUtil;

@Data
public class BrokerArgument implements Serializable {
    @Option(names = {"-p", "--configPath"}, description = "config path")
    private String configPath;

    @Option(names = {"-b", "--brokerConfig"}, description = "broker config file")
    private String brokerConfig;

    @Option(names = {"-s", "--storeConfig"}, description = "store config file")
    private String storeConfig;

    @Option(names = {"-r", "--registry"}, description = "registry address: addr1,addr2,...")
    private String registry;

    @Option(
        names = {"-e", "--env"},
        defaultValue = CliConstants.DEFAULT_ENV,
        description = "running environment: embedded, develop, production, docker, benchmark"
    )
    private String env;

    @Option(
        names = {"-o", "--role"},
        defaultValue = CliConstants.DEFAULT_ROLE,
        description = "server role: standalone, master, slave, backup"
    )
    private String role;

    public String getConfigPath() {
        if (StringUtil.notBlank(configPath)) {
            return configPath;
        }

        URL resource = this.getClass().getClassLoader().getResource("");
        if (null == resource) {
            throw new RuntimeException("Unable to find config path");
        }

        configPath = resource.getPath();
        return configPath;
    }


    public String getBrokerConfig() {
        if (StringUtil.notBlank(brokerConfig)) {
            return brokerConfig;
        }

        brokerConfig = getConfigPath()
            + File.separator
            + CliConstants.BROKER_CONFIG_FILE;

        return brokerConfig;
    }

    public String getStoreConfig() {
        if (StringUtil.notBlank(storeConfig)) {
            return storeConfig;
        }

        storeConfig = getConfigPath()
            + File.separator
            + CliConstants.STORE_CONFIG_FILE;

        return storeConfig;
    }

    public String getRegistry() {
        if (StringUtil.notBlank(registry)) {
            return registry;
        }

        registry = CliConstants.getDefaultRegistry();

        return registry;
    }

    public String getEnv() {
        if (StringUtil.notBlank(env)) {
            return env;
        }

        env = CliConstants.DEFAULT_ENV;
        return env;
    }

    public String getRole() {
        if (StringUtil.notBlank(role)) {
            return role;
        }

        role = CliConstants.DEFAULT_ROLE;
        return role;
    }

    public void validate() {

    }

    public StoreArgument toStoreArgument() {
        StoreArgument storeArgument = new StoreArgument();
        BeanUtil.copyProperties(this, storeArgument);
        return storeArgument;
    }
}
