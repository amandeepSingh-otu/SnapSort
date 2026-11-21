package com.snapsort.config;

import java.util.concurrent.Executor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** A small, bounded pool for receipt processing, so a burst of uploads can't exhaust threads. */
@Configuration
@EnableAsync
public class AsyncConfig {

    public static final String RECEIPT_EXECUTOR = "receiptExecutor";

    @Bean(name = RECEIPT_EXECUTOR)
    public Executor receiptExecutor(AppProperties props) {
        var p = props.processing();
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(p.workers());
        executor.setMaxPoolSize(p.workers());
        executor.setQueueCapacity(p.queueCapacity());
        executor.setThreadNamePrefix("receipt-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.initialize();
        return executor;
    }
}
