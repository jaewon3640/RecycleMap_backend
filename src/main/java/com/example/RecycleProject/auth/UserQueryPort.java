package com.example.RecycleProject.auth;

import java.util.Collection;
import java.util.Map;

/** 사용자 조회 포트. */
public interface UserQueryPort {

    /** id → 이름 (인계서 이력의 actor 표시용). 없는 id 는 결과에 없다. */
    Map<Long, String> findNames(Collection<Long> userIds);

    /** 계근기가 남기는 이력의 actor (V6 이 만드는 system-scale 계정, 로그인 불가). */
    Long scaleSystemUserId();
}
