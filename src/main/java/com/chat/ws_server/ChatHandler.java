package com.chat.ws_server;

import java.time.Instant;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import net.logstash.logback.argument.StructuredArguments;

/**
 * ChatHandler — gestiona el ciclo de vida de cada sesión WebSocket.
 * 
 * Observabilidad incluida:
 * - Métricas (Micrometer): ws.messages.received, ws.messages.broadcast, ws.sessions.active
 * - Trazas (Micrometer Tracing + Zipkin): span por cada mensaje procesado
 * - Logs estructurados (Logstash): JSON con campos username, session_id, etc.
 */
@Component
public class ChatHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(ChatHandler.class);

    private final Set<WebSocketSession> sessions = new CopyOnWriteArraySet<>();
    private final ObjectMapper mapper = new ObjectMapper();

    // ── Métricas ────────────────────────────────────────
    private final Counter messagesReceived;
    private final Counter messagesBroadcast;

    // ── Trazas ──────────────────────────────────────────
    private final Tracer tracer;

    public ChatHandler(MeterRegistry registry, @Autowired(required = false) Tracer tracer) {
        this.tracer = tracer;

        // Counter: total de mensajes recibidos (solo sube)
        this.messagesReceived = Counter.builder("ws.messages.received")
                .description("Total de mensajes recibidos del cliente")
                .register(registry);

        // Counter: mensajes enviados en broadcast (puede ser N por mensaje)
        this.messagesBroadcast = Counter.builder("ws.messages.broadcast")
                .description("Total de mensajes enviados a clientes")
                .register(registry);

        // Gauge: valor actual de sesiones abiertas (sube y baja)
        Gauge.builder("ws.sessions.active", sessions, Set::size)
                .description("Sesiones WebSocket activas en este momento")
                .register(registry);
    }

    // ── Se llama cuando un cliente se CONECTA ──────────
    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        sessions.add(session);

        log.info("WS_CONNECTED",
            StructuredArguments.kv("session_id", session.getId()),
            StructuredArguments.kv("active_sessions", sessions.size())
        );

        broadcast(new ChatMessage("system", "Un usuario se conectó", sessions.size()));
    }

    // ── Se llama cuando llega un MENSAJE de texto ──────
    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        // Crear un span para esta operación (solo si Tracer está disponible)
        Span span = tracer != null
                ? tracer.nextSpan().name("ws.handle-message").tag("session.id", session.getId()).start()
                : null;

        Tracer.SpanInScope scope = null;
        try {
            if (tracer != null && span != null) {
                scope = tracer.withSpan(span);
            }

            messagesReceived.increment();

            ChatMessage incoming = mapper.readValue(message.getPayload(), ChatMessage.class);

            // Tags que aparecerán en Zipkin
            if (span != null) {
                span.tag("chat.username", incoming.getUsername());
                span.tag("chat.text_length", String.valueOf(incoming.getText().length()));
                span.tag("chat.active_users", String.valueOf(sessions.size()));
            }

            log.info("WS_MESSAGE",
                StructuredArguments.kv("username", incoming.getUsername()),
                StructuredArguments.kv("message_length", incoming.getText().length()),
                StructuredArguments.kv("active_sessions", sessions.size())
            );

            // Armar mensaje de salida con timestamp del servidor
            ChatMessage outgoing = new ChatMessage();
            outgoing.setType("message");
            outgoing.setUsername(incoming.getUsername());
            outgoing.setText(incoming.getText());
            outgoing.setTimestamp(Instant.now().toString());

            broadcast(outgoing);

        } catch (Exception e) {
            if (span != null) span.error(e); // Marca el span como FAILED en Zipkin
            log.error("Error procesando mensaje: {}", e.getMessage(), e);
        } finally {
            if (scope != null) scope.close();
            if (span != null) span.end(); // Siempre cerrar el span, incluso si hay error
        }
    }

    // ── Se llama cuando un cliente se DESCONECTA ───────
    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
        sessions.remove(session);

        log.info("WS_DISCONNECTED",
            StructuredArguments.kv("session_id", session.getId()),
            StructuredArguments.kv("close_status", status.getCode()),
            StructuredArguments.kv("active_sessions", sessions.size())
        );

        broadcast(new ChatMessage("system", "Un usuario se desconectó", sessions.size()));
    }

    // ── Broadcast: envía a TODAS las sesiones abiertas ─
    private void broadcast(ChatMessage msg) {
        try {
            String json = mapper.writeValueAsString(msg);
            TextMessage frame = new TextMessage(json);

            for (WebSocketSession s : sessions) {
                if (s.isOpen()) {
                    try {
                        synchronized (s) { // WebSocketSession NO es thread-safe al escribir
                            s.sendMessage(frame);
                        }
                        messagesBroadcast.increment(); // +1 por cada cliente que recibe
                    } catch (Exception e) {
                        log.warn("Canal interrumpido en sesión: {}", s.getId());
                        sessions.remove(s);
                    }
                } else {
                    sessions.remove(s);
                }
            }
        } catch (Exception e) {
            log.error("Error en broadcast: {}", e.getMessage(), e);
        }
    }
}