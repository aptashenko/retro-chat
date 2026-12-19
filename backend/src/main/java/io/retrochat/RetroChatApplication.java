package io.retrochat;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class RetroChatApplication {

  public static void main(String[] args) {
    SpringApplication.run(RetroChatApplication.class, args);
  }
}
