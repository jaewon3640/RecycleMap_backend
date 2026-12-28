package com.example.RecycleProject.scale.internal.repository;

import com.example.RecycleProject.scale.internal.domain.ReadingResult;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;

/** 받은 메시지 번호 (mqtt_message). 중복 판단의 유일한 기준 (§5c-2). */
@Repository
@RequiredArgsConstructor
public class MqttMessageRepository {

    private final JdbcTemplate jdbc;

    /**
     * 처음 보는 번호면 넣고 true, 이미 있으면 false. "있나 보고 넣기" 는 동시에 온 둘이 모두 통과하므로 INSERT 를 먼저 한다.
     * 같은 번호를 다른 트랜잭션이 처리 중이면 그 트랜잭션이 끝날 때까지 기다린다: 커밋되면 false, 롤백되면 true.
     */
    public boolean insertIfNew(String messageId, LocalDateTime receivedAt) {
        try {
            jdbc.update("INSERT INTO mqtt_message (message_id, received_at) VALUES (?, ?)", messageId, receivedAt);
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    public void saveResult(String messageId, ReadingResult result) {
        jdbc.update("UPDATE mqtt_message SET first_result = ? WHERE message_id = ?", result.name(), messageId);
    }
}
