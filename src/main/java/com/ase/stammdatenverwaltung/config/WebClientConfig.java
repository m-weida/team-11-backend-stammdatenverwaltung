package com.ase.stammdatenverwaltung.config;

import io.netty.channel.ChannelOption;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;

/** Configuration class for WebClient. Provides a WebClient bean for making HTTP requests. */
@Configuration
public class WebClientConfig {

  private static final int CONNECT_TIMEOUT_MILLIS = 2_000;
  private static final Duration RESPONSE_TIMEOUT = Duration.ofSeconds(5);

  /**
   * Creates and configures a WebClient bean.
   *
   * @return A configured WebClient instance.
   */
  @Bean
  WebClient webClient() {
    // Without limits, an unreachable server would block every request for a long time.
    HttpClient httpClient =
        HttpClient.create()
            .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, CONNECT_TIMEOUT_MILLIS)
            .responseTimeout(RESPONSE_TIMEOUT);
    return WebClient.builder().clientConnector(new ReactorClientHttpConnector(httpClient)).build();
  }
}
