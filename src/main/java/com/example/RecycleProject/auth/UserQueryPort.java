package com.example.RecycleProject.auth;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/**
 * 사용자 조회 포트.
 * Board.user, Feedback.user 가 JPA 연관관계(FK)라서 값이 아니라 User 엔티티를 돌려준다.
 * 없을 때의 예외(메시지)는 호출하는 쪽이 정한다.
 */
public interface UserQueryPort {

    Optional<User> findUser(Long userId);

    /** id → 이름 (인계서 이력의 actor 표시용). 없는 id 는 결과에 없다. */
    Map<Long, String> findNames(Collection<Long> userIds);

    /** 계근기가 남기는 이력의 actor (V6 이 만드는 system-scale 계정, 로그인 불가). */
    Long scaleSystemUserId();
}
