package com.example.RecycleProject.scale.internal.config;

import com.example.RecycleProject.scale.internal.service.ReadingReceiver;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.integration.channel.DirectChannel;
import org.springframework.integration.mqtt.core.DefaultMqttPahoClientFactory;
import org.springframework.integration.mqtt.inbound.MqttPahoMessageDrivenChannelAdapter;
import org.springframework.integration.mqtt.support.DefaultPahoMessageConverter;
import org.springframework.integration.mqtt.support.MqttHeaders;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.SubscribableChannel;

/**
 * 계근기 구독 (docs/mqtt-api-contract.md §0). mqtt.enabled=false 면 구독만 빠지고 API 는 그대로 동작한다.
 * <ul>
 *   <li>cleanSession = false + 고정 clientId: 앱이 꺼진 동안 온 메시지를 브로커가 보관한다. 앱을 두 대 띄우려면 clientId 가 달라야 한다.</li>
 *   <li>DirectChannel: Paho 콜백 스레드에서 처리와 커밋까지 끝낸다. 콜백이 정상으로 끝나야 Paho 가 ACK(PUBACK)를 보낸다.
 *       ExecutorChannel 로 바꾸면 커밋 전에 ACK 가 나가 메시지를 잃을 수 있다.</li>
 *   <li>처리가 예외로 끝나면 ACK 없이 연결이 끊기고, 자동 재연결 뒤 브로커가 다시 보낸다.</li>
 * </ul>
 */
@Configuration
@ConditionalOnProperty(name = "mqtt.enabled", havingValue = "true")
@EnableConfigurationProperties(MqttConfig.Properties.class)
class MqttConfig {

    static final String TOPIC = "scale/+/+/reading";

    @ConfigurationProperties("mqtt")
    record Properties(String url, String clientId, String username, String password) {
    }

    @Bean
    SubscribableChannel scaleReadingChannel() {
        return new DirectChannel();
    }

    @Bean
    MqttPahoMessageDrivenChannelAdapter scaleReadingSubscriber(Properties properties, SubscribableChannel scaleReadingChannel) {
        MqttConnectOptions options = new MqttConnectOptions();
        options.setServerURIs(new String[]{properties.url()});
        options.setCleanSession(false);
        options.setAutomaticReconnect(true);
        options.setMaxReconnectDelay(10_000);
        if (properties.username() != null && !properties.username().isBlank()) {
            options.setUserName(properties.username());
            options.setPassword(properties.password() == null ? new char[0] : properties.password().toCharArray());
        }
        DefaultMqttPahoClientFactory factory = new DefaultMqttPahoClientFactory();
        factory.setConnectionOptions(options);

        MqttPahoMessageDrivenChannelAdapter adapter = new MqttPahoMessageDrivenChannelAdapter(properties.clientId(), factory, TOPIC);
        DefaultPahoMessageConverter converter = new DefaultPahoMessageConverter();
        converter.setPayloadAsBytes(true); // 깨진 문자도 원문 그대로 받는다
        adapter.setConverter(converter);
        adapter.setQos(1);
        // 밀린 메시지가 많으면 구독 응답을 못 읽고 이 시간만큼 멈출 수 있다. 브로커의 max_inflight_messages 10 이 막고, 다른 브로커에서도 기본값 30초까지는 멈추지 않게 한다.
        adapter.setCompletionTimeout(5_000);
        adapter.setOutputChannel(scaleReadingChannel);
        return adapter;
    }

    @Bean
    MessageHandler scaleReadingHandler(ReadingReceiver receiver, SubscribableChannel scaleReadingChannel) {
        MessageHandler handler = message -> receiver.receive(
                message.getHeaders().get(MqttHeaders.RECEIVED_TOPIC, String.class), (byte[]) message.getPayload());
        scaleReadingChannel.subscribe(handler);
        return handler;
    }
}
