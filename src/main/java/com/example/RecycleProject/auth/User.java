package com.example.RecycleProject.auth;

import com.example.RecycleProject.region.Region;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.time.ZoneId;

@Entity
@Table(
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_users_email", columnNames = "email")
        }
)
// 테이블 전략을 통해서 짜자 Colmn은 확장에 용이 하지 않음
@Getter
@Setter //대신에 초기화 메서드를 설정하는것이 유리할듯 하다.
@NoArgsConstructor
public class User {
    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul"); // 시각은 JVM 시간대와 상관없이 한국 시각으로 남긴다

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "user_id")
    private Long id;

    @Column(length = 100, nullable = false)
    private String email;

    @Column(name="password_hash", nullable=false, length=255)
    private String password;

    @Column(length = 50)
    private String name;
    // 10글자 제한, null이여도 된다.

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role = Role.USER;
    /*
    enum 타입을 지정, 반드시 문자열을 이용한 타입으로 지정요망
    role은 USER로 고정한다. DB에서 ADMIN 변경
     */


    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "region_id", nullable = true)
    private Region region;

    // 소속 사업장 (company 모듈). 모듈 경계를 넘는 JPA 연관관계 대신 id 만 둔다. 시민·관리자는 null
    @Column(name = "company_id")
    private Long companyId;


    @PrePersist
    public void prePersist() {
        this.createdAt = LocalDateTime.now(ZONE);
        this.updatedAt = this.createdAt;
    }

    @PreUpdate
    public void preUpdate() {
        this.updatedAt = LocalDateTime.now(ZONE);
    }


    public static User createUser(String email, String password, String name) {
        User user = new User();
        user.email = email;
        user.password = password;
        user.name = name;
        user.role = Role.USER;
        return user;
    }

    public void updateRegion(Region region){
        this.region = region;
    }
}
