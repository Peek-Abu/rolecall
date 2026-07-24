package com.rolecall.pool;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

@Component
public class BoardSeeder {
  private static final Logger log = LoggerFactory.getLogger(BoardSeeder.class);

  private final BoardPoolRepository boards;

  public BoardSeeder(BoardPoolRepository boards) {
    this.boards = boards;
  }

  /** Idempotently load classpath:seed-boards.csv. Returns count of newly inserted boards. */
  public int seedFromClasspath() {
    int inserted = 0;
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(
        new ClassPathResource("seed-boards.csv").getInputStream(), StandardCharsets.UTF_8))) {
      String line;
      while ((line = reader.readLine()) != null) {
        line = line.trim();
        if (line.isEmpty() || line.startsWith("#")) continue;
        String[] parts = line.split(",", 3);
        if (parts.length < 3) {
          log.warn("skipping malformed seed line: {}", line);
          continue;
        }
        Provider provider = Provider.valueOf(parts[0].trim().toUpperCase());
        String token = parts[1].trim();
        String companyName = parts[2].trim();
        if (boards.findByProviderAndToken(provider, token).isEmpty()) {
          boards.save(new BoardPool(provider, token, companyName));
          inserted++;
        }
      }
    } catch (Exception e) {
      throw new IllegalStateException("Seeding failed", e);
    }
    log.info("seeded {} new boards", inserted);
    return inserted;
  }

  @Component
  @ConditionalOnProperty(name = "rolecall.seed.enabled", havingValue = "true")
  static class SeedOnStartup implements CommandLineRunner {
    private final BoardSeeder seeder;

    SeedOnStartup(BoardSeeder seeder) {
      this.seeder = seeder;
    }

    @Override
    public void run(String... args) {
      seeder.seedFromClasspath();
    }
  }
}
