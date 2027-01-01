package com.example.RecycleProject.outbox;

import java.time.LocalDateTime;

/** 업무 변경을 밖으로 알릴 이벤트를 남기는 포트. 호출한 트랜잭션에 합류하므로 업무 변경과 함께 커밋되고 함께 롤백된다. */
public interface OutboxPort {

    String MANIFEST = "MANIFEST";
    String MANIFEST_STATUS_CHANGED = "MANIFEST_STATUS_CHANGED";

    /** payload 는 JSON 으로 저장한다. 위치추적이 꺼져 있으면(발행할 릴레이가 없다) 아무것도 쓰지 않는다 (계약 §3b-2). */
    void append(String aggregateType, long aggregateId, String eventType, Object payload);

    /**
     * before(서울 시각) 전에 발행을 마친 행을 최대 limit 건 지우고 지운 수를 돌려준다. 발행하지 못한 행은 지우지 않는다 (계약 §3d-1).
     * 부른 쪽 트랜잭션과 따로 바로 커밋한다.
     */
    int deletePublishedBefore(LocalDateTime before, int limit);
}
