package com.ebee;

import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.retry.annotation.EnableRetry;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
@EnableRetry
@EnableSchedulerLock(defaultLockAtMostFor = "10m")
public class EbeeApplication {

    /** The business runs on Sri Lanka time; "today", report ranges and stored timestamps all follow the JVM zone. */
    public static final String BUSINESS_ZONE = "Asia/Colombo";

    public static void main(String[] args) {
        // Before anything reads the clock or opens a database connection (pgjdbc copies the JVM zone
        // into the session, which also makes NOW() column defaults agree with the application).
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(BUSINESS_ZONE));
        SpringApplication.run(EbeeApplication.class, args);
    }

}