package com.example.RecycleProject.catalog.internal.domain;

import com.example.RecycleProject.catalog.internal.exception.ScheduleException;
import jakarta.persistence.*;
import lombok.Getter;

@Table(
        name = "disposal_schedule",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_region_category", // 제약 조건 이름
                        columnNames = {"region_id", "category"} // 이 두 컬럼의 조합은 유일해야 함
                )
        }
)

@Getter
@Entity
public class DisposalSchedule { // 배출일정

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "schedule_id")
    private Long id;

    @Enumerated(EnumType.STRING)
    private Category category;

    @Column(nullable = false)
    private String disposal_day;

    private String disposal_time;

    // region 모듈의 엔티티를 참조하지 않고 FK 값만 가진다 (DB 의 FK 제약은 그대로)
    @Column(name = "region_id")
    private Long regionId;

    //값을 생성하는 메서드의 책임은 엔티티에 있음
    public static DisposalSchedule createSchedule
            (Long regionId, Category category, String disposal_day, String disposal_time) {
        if (regionId == null) {
            // 입력 누락이므로 404(RegionNotFound)가 아니라 400
            throw new ScheduleException("지역은 필수 입력값 입니다.");
        }

        if (category == null) {
            throw new ScheduleException("카테고리는 필수 입력값 입니다");
        }
        DisposalSchedule schedule = new DisposalSchedule();

        schedule.regionId = regionId;
        schedule. category = category;
        schedule.disposal_day = disposal_day;
        schedule.disposal_time = disposal_time;

        return schedule;

    }

}
