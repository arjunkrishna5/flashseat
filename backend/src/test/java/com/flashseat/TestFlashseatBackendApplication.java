package com.flashseat;

import org.springframework.boot.SpringApplication;

public class TestFlashseatBackendApplication {

	public static void main(String[] args) {
		SpringApplication.from(FlashseatBackendApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
