package club.ttg.findgame.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@Getter
@Setter
@ConfigurationProperties(prefix = "contact-check")
public class ContactCheckProperties {

    private boolean enabled = true;
    private String telegramUrl = "https://t.me";
    private String discordUrl = "https://discord.com";
    private Duration connectTimeout = Duration.ofSeconds(1);
    private Duration readTimeout = Duration.ofSeconds(3);
}
