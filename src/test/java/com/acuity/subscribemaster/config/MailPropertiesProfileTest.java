package com.acuity.subscribemaster.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.io.ClassPathResource;

/**
 * Checks that the SMTP timeouts in the base {@code application.yaml} (FR-30, #180) still apply when
 * the {@code prod} profile is active.
 *
 * <p>{@code application-prod.yaml} has its own {@code spring.mail.properties} map (auth and
 * STARTTLS). If a profile's map replaced the base one instead of merging with it, prod would lose
 * the timeouts and a silent SMTP server could hang registration with no limit again, while every
 * test that runs without the prod profile stayed green.
 *
 * <p>A full application context with the prod profile needs a real Vault and mail server, so this
 * binds the two files directly, with no Spring context: the prod file is added first so it takes
 * priority, as Spring Boot orders a profile-specific file above the base one. {@code
 * AuthControllerIT} covers the running application with the base file alone.
 */
class MailPropertiesProfileTest {

  @Test
  void prodProfile_keepsBaseSmtpTimeoutsAlongsideItsOwnMailProperties() throws IOException {
    // Arrange -- prod first, so it wins on any key both files set
    var loader = new YamlPropertySourceLoader();
    var sources = new MutablePropertySources();
    loader
        .load("application-prod.yaml", new ClassPathResource("application-prod.yaml"))
        .forEach(sources::addLast);
    loader
        .load("application.yaml", new ClassPathResource("application.yaml"))
        .forEach(sources::addLast);
    var binder = new Binder(ConfigurationPropertySources.from(sources));

    // Act
    Map<String, String> mailProperties =
        binder
            .bind("spring.mail.properties", Bindable.mapOf(String.class, String.class))
            .get(); // throws if nothing bound at all

    // Assert -- the base timeouts and prod's own entries are both present: the maps merged
    assertThat(mailProperties)
        .containsEntry("mail.smtp.connectiontimeout", "5000")
        .containsEntry("mail.smtp.timeout", "5000")
        .containsEntry("mail.smtp.writetimeout", "5000")
        .containsEntry("mail.smtp.auth", "true")
        .containsEntry("mail.smtp.starttls.enable", "true")
        .containsEntry("mail.smtp.starttls.required", "true");
  }
}
