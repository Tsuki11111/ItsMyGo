package com.tsuk1.itsmygo;

import com.tsuk1.itsmygo.common.properties.AdminGovernanceProperties;
import com.tsuk1.itsmygo.common.properties.AfterSaleProperties;
import com.tsuk1.itsmygo.common.properties.AgentActionProperties;
import com.tsuk1.itsmygo.common.properties.AgentEvalProperties;
import com.tsuk1.itsmygo.common.properties.AgentProperties;
import com.tsuk1.itsmygo.common.properties.KnowledgeImportProperties;
import com.tsuk1.itsmygo.common.properties.LogisticsProperties;
import com.tsuk1.itsmygo.common.properties.CartCountProperties;
import com.tsuk1.itsmygo.common.properties.OrderCreateProperties;
import com.tsuk1.itsmygo.common.properties.OrderTimeoutProperties;
import com.tsuk1.itsmygo.common.properties.ProductCleanupProperties;
import com.tsuk1.itsmygo.common.properties.RateLimitProperties;
import com.tsuk1.itsmygo.common.properties.RbacProperties;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@MapperScan("com.tsuk1.itsmygo.mapper")
@EnableScheduling
@EnableConfigurationProperties({RateLimitProperties.class, AgentProperties.class,
        AgentActionProperties.class, AgentEvalProperties.class, LogisticsProperties.class,
        KnowledgeImportProperties.class, OrderTimeoutProperties.class,
        AdminGovernanceProperties.class, AfterSaleProperties.class,
        OrderCreateProperties.class, RbacProperties.class, ProductCleanupProperties.class,
        CartCountProperties.class})
public class ItsMyGoApplication {

    public static void main(String[] args) {
        SpringApplication.run(ItsMyGoApplication.class, args);
    }

}
