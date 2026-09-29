package dev.jobradar.harvest.hostlimit;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class HostLimitConfiguration {

    @Bean
    Sleeper sleeper() {
        return Thread::sleep;
    }
}
