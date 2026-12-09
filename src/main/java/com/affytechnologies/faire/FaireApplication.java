package com.affytechnologies.faire;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@ConfigurationPropertiesScan({"com.affytechnologies.faire.config"})
@SpringBootApplication
@EnableScheduling
public class FaireApplication {

  public static void main(String[] args) {
    SpringApplication.run(FaireApplication.class, args);
  }
}
