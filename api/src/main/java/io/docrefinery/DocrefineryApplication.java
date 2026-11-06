package io.docrefinery;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Docrefinery 應用進入點。
 *
 * <p>刻意放在根套件 {@code io.docrefinery}：自動設定的掃描範圍因此涵蓋 storage 模組的
 * JPA 實體與 Repository（{@code io.docrefinery.storage}），不必另外宣告 EntityScan。
 */
@SpringBootApplication
@EnableScheduling
@ConfigurationPropertiesScan
public class DocrefineryApplication {

    public static void main(String[] args) {
        SpringApplication.run(DocrefineryApplication.class, args);
    }
}
