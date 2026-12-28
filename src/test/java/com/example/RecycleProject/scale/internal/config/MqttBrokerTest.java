package com.example.RecycleProject.scale.internal.config;

import com.example.RecycleProject.scale.internal.domain.ReadingResult;
import com.example.RecycleProject.scale.internal.service.ReadingReceiver;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.integration.config.EnableIntegration;
import org.springframework.boot.test.util.TestPropertyValues;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 구독 설정이 약속을 지키는지 실제 Mosquitto(localhost:1883, docker compose up -d mosquitto)로 확인한다. 처리 로직은 대역이다.
 * 브로커가 필요해서 일반 test 에서 빠지고 ./gradlew mqttExperiment 로만 돈다.
 */
@Tag("mqtt-experiment")
class MqttBrokerTest {

    private static final String URL = System.getenv().getOrDefault("MQTT_URL", "tcp://localhost:1883");

    private String url = URL;
    private final String clientId = "test-" + UUID.randomUUID();
    private final String topic = "scale/900000001/1/reading"; // 없는 처리 회사
    private final List<String> received = new CopyOnWriteArrayList<>();
    private final AtomicInteger failures = new AtomicInteger();

    @Configuration
    @EnableIntegration
    static class Infrastructure {
    }

    @AfterEach
    void removeSession() throws Exception {
        try (MqttClient client = connect(clientId)) { // cleanSession = true 로 붙으면 브로커가 보관하던 구독이 지워진다
            client.disconnect();
        }
    }

    @Test
    @DisplayName("처리가 예외로 끝나면 ACK 하지 않는다: 다시 붙은 뒤 같은 메시지를 또 받고, 뒤의 메시지도 잃지 않는다")
    void failedMessageIsRedelivered() throws Exception {
        failures.set(2); // 처음 두 번은 DB 가 죽은 것처럼 실패
        try (var app = start()) {
            publish("one", "two");
            await(() -> received.contains("two") && received.contains("one"));
            Thread.sleep(500);
            assertThat(received).containsOnlyOnce("one").containsOnlyOnce("two");
            assertThat(failures.get()).isLessThanOrEqualTo(0);
        }
    }

    @Test
    @DisplayName("앱이 꺼진 동안 온 메시지는 다시 켜면 받는다 (cleanSession = false + 고정 clientId)")
    void messagesWhileDown() throws Exception {
        try (var app = start()) {
            publish("before");
            await(() -> received.contains("before"));
        }
        publish("down-1", "down-2");
        Thread.sleep(300);
        assertThat(received).containsExactly("before");
        try (var app = start()) {
            await(() -> received.size() == 3);
            assertThat(received).containsExactly("before", "down-1", "down-2");
        }
    }

    @Test
    @DisplayName("밀린 메시지가 Paho 수신 큐(10칸)보다 많아도 다시 켜면 바로 흐른다")
    void backlogDoesNotStall() throws Exception {
        try (var app = start()) {
            publish("before");
            await(() -> received.contains("before"));
        }
        String[] backlog = java.util.stream.IntStream.range(0, 100).mapToObj(i -> "down-" + i).toArray(String[]::new);
        publish(backlog);
        long from = System.nanoTime();
        try (var app = start()) {
            await(() -> received.size() >= 101);
            assertThat(received.subList(1, received.size())).containsExactly(backlog);
            assertThat((System.nanoTime() - from) / 1_000_000).as("ms").isLessThan(4_000); // 구독 확인 제한 시간(5초)을 다 쓰면 실패
        }
    }

    @Test
    @DisplayName("브로커보다 앱이 먼저 떠도 앱은 살아 있고, 브로커가 뜨면 저절로 붙는다")
    void brokerStartsLater() throws Exception {
        int port;
        try (ServerSocket free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        url = "tcp://localhost:" + port;
        try (var app = start()) {
            Thread.sleep(1_000);
            try (ServerSocket late = new ServerSocket(port)) { // 이제 뜬 브로커: 진짜 브로커로 그대로 넘겨주는 중계
                Thread relay = new Thread(() -> relay(late));
                relay.setDaemon(true);
                relay.start();
                // 구독이 끝나기 전에 발행한 것은 받을 수 없으므로 받을 때까지 보낸다
                await(() -> {
                    try {
                        publish("hello");
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                    return received.contains("hello");
                });
            }
        }
    }

    private static void relay(ServerSocket server) {
        URI broker = URI.create(URL);
        try {
            while (true) {
                Socket in = server.accept();
                Socket out = new Socket(broker.getHost(), broker.getPort());
                pump(in, out);
                pump(out, in);
            }
        } catch (IOException e) {
            // 테스트가 끝나 닫혔다
        }
    }

    private static void pump(Socket from, Socket to) {
        Thread thread = new Thread(() -> {
            try (from; to) {
                from.getInputStream().transferTo(to.getOutputStream());
            } catch (IOException e) {
                // 한쪽이 끊으면 끝
            }
        });
        thread.setDaemon(true);
        thread.start();
    }

    private AnnotationConfigApplicationContext start() {
        ReadingReceiver receiver = mock(ReadingReceiver.class);
        when(receiver.receive(any(), any())).thenAnswer(call -> {
            if (!topic.equals(call.getArgument(0))) return ReadingResult.PENDING; // 같은 브로커의 다른 메시지
            if (failures.getAndDecrement() > 0) throw new IllegalStateException("DB 연결 실패 (테스트)");
            received.add(new String(call.<byte[]>getArgument(1), StandardCharsets.UTF_8));
            return ReadingResult.MATCHED;
        });
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        TestPropertyValues.of("mqtt.enabled=true", "mqtt.url=" + url, "mqtt.client-id=" + clientId).applyTo(context);
        context.registerBean(ReadingReceiver.class, () -> receiver);
        context.register(Infrastructure.class, MqttConfig.class);
        context.refresh();
        return context;
    }

    private void publish(String... payloads) throws Exception {
        try (MqttClient client = connect("pub-" + UUID.randomUUID())) {
            for (String p : payloads) client.publish(topic, p.getBytes(StandardCharsets.UTF_8), 1, false);
            client.disconnect();
        }
    }

    private static MqttClient connect(String clientId) throws Exception {
        MqttClient client = new MqttClient(URL, clientId, new MemoryPersistence());
        client.connect(new MqttConnectOptions());
        return client;
    }

    private static void await(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + 40_000_000_000L;
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("40초 안에 끝나지 않음").isLessThan(deadline);
            Thread.sleep(50);
        }
    }
}
