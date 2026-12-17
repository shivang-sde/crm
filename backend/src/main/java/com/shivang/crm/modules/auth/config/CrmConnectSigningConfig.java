package com.shivang.crm.modules.auth.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.shivang.crm.modules.connect.CrmConnectHandoffTokenSigner;

@Configuration
@ConditionalOnProperty(prefix = "connect.signing", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(CrmConnectSigningProperties.class)
public class CrmConnectSigningConfig {

    @Bean
    public CrmConnectHandoffTokenSigner crmConnectHandoffTokenSigner(CrmConnectSigningProperties properties) {
        return new CrmConnectHandoffTokenSigner(properties.loadPrivateKey(), properties.resolvedKeyId());
    }
}
