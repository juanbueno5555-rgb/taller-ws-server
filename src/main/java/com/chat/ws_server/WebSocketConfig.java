package com.chat.ws_server;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket   
public class WebSocketConfig implements WebSocketConfigurer {

    private final ChatHandler chatHandler;

    public WebSocketConfig(ChatHandler chatHandler) {
        this.chatHandler = chatHandler;
        System.out.println("🔥 ¡¡SPRING BOOT CARGÓ LA CONFIGURACIÓN DE WEBSOCKETS CORRECTAMENTE!!");
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry
            .addHandler(chatHandler, "/chat")
            // 1. Permitimos explícitamente cualquier origen para desarrollo local
            .setAllowedOrigins("*");
    }
}