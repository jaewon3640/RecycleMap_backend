package com.example.RecycleProject.auth.internal.token;

import java.time.Duration;
import java.util.Optional;

/** 서버가 보관하는 토큰 상태(refresh 보관본, 로그아웃 블랙리스트, 재발급 락). 저장소가 Redis 라는 사실을 숨긴다. */
public interface TokenStore {

    void saveRefresh(Long userId, String refreshToken);

    /** 보관본이 있고 값이 같을 때만 true (로그아웃했거나 다른 토큰으로 바뀌었으면 false). */
    boolean matchesRefresh(Long userId, String refreshToken);

    void deleteRefresh(Long userId);

    void blacklist(String accessToken, Duration ttl);

    boolean isBlacklisted(String accessToken);

    /** 재발급 락을 잡으면 소유 토큰을, 이미 다른 요청이 잡고 있으면 empty 를 돌려준다. */
    Optional<String> tryLock(Long userId);

    /** 내 소유 토큰일 때만 락을 푼다. 풀었으면 true, 이미 만료됐거나 남의 락이면 false. */
    boolean unlock(Long userId, String lockToken);
}
