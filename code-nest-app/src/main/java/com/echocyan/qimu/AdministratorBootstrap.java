package com.echocyan.qimu;

import com.echocyan.qimu.user.api.AdministratorBootstrapApi;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** 本地一次性命令，无固定密码，无 HTTP 提权入口。 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "security.bootstrap.enabled", havingValue = "true")
public class AdministratorBootstrap implements ApplicationRunner {

    private final AdministratorBootstrapApi bootstrap;
    private final Environment environment;
    private final ConfigurableApplicationContext context;

    @Override
    public void run(ApplicationArguments args) {
        String username = environment.getRequiredProperty("CODE_NEST_BOOTSTRAP_USERNAME");
        String password = environment.getRequiredProperty("CODE_NEST_BOOTSTRAP_PASSWORD");
        long id = bootstrap.initialize(username, password);
        log.info("本地管理员初始化成功: userId={}", id);
        context.close();
    }
}
