package com.example.RecycleProject.catalog.internal.dto;

import com.example.RecycleProject.catalog.internal.domain.DisposalSchedule;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.io.Serializable;

@Data
@NoArgsConstructor
public class DisposalScheduleResponse implements Serializable {
    private Long id;
    private String category;
    private String dayOfWeek;
    private String regionName;

    //.name()을 호출하면 Enum 상수의 이름(글자)을 그대로 가져온다. ENUM 내장 메서드

    public DisposalScheduleResponse(DisposalSchedule disposalSchedule, String regionName) {
        this.id = disposalSchedule.getId();
        this.category = disposalSchedule.getCategory().name();
        this.dayOfWeek = disposalSchedule.getDisposal_day();
        this.regionName = regionName;
    }
}
