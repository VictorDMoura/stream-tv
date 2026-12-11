package com.victordmoura.streamtv;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class StreamTvBackendApplication {

	public static void main(String[] args) {
		SpringApplication.run(StreamTvBackendApplication.class, args);
	}

}
