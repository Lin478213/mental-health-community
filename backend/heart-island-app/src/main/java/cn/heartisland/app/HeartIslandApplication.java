package cn.heartisland.app;

import cn.heartisland.app.config.HeartIslandProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(HeartIslandProperties.class)
public class HeartIslandApplication {

    public static void main(String[] args) {
        SpringApplication.run(HeartIslandApplication.class, args);
    }
}
