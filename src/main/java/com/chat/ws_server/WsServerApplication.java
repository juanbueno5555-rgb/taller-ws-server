package com.chat.ws_server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

// 👇 Forzamos a Spring a escanear absolutamente todo el grupo "com.chat"
@SpringBootApplication(scanBasePackages = "com.chat")
public class WsServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(WsServerApplication.class, args);
    }
}