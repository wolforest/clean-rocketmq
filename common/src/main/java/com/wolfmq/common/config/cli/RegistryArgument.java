package com.wolfmq.common.config.cli;

import java.io.File;
import java.io.Serializable;
import java.net.URL;
import lombok.Data;
import picocli.CommandLine.Option;
import cn.coderule.common.util.lang.string.StringUtil;

@Data
public class RegistryArgument implements Serializable {
    @Option(names = {"-p", "--configPath"}, description = "config path")
    private String configPath;

    @Option(names = {"-r", "--registryConfig"}, description = "registry config file")
    private String registryConfig;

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

    public String getRegistryConfig() {
        if (StringUtil.notBlank(registryConfig)) {
            return registryConfig;
        }

        registryConfig = getConfigPath()
            + File.separator
            + CliConstants.REGISTRY_CONFIG_FILE;

        return registryConfig;
    }

    public String getEnv() {
        if (StringUtil.notBlank(env)) {
            return env;
        }

        env = CliConstants.DEFAULT_ENV;
        return env;
    }

    public void validate() {

    }
}
