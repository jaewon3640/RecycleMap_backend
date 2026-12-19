package com.example.RecycleProject.catalog.internal.dto;

import com.example.RecycleProject.catalog.internal.domain.Category;
import com.example.RecycleProject.catalog.internal.domain.DisposalSchedule;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class DisposalScheduleRequest {

    @NotNull(message = "지역정보는 필수 입니다.")
    private Long regionId;
    //사용자는 글자를 보나, 이제 실제로는 Region시에 id를 통해서 판별해야되므로
    //객체가 아닌 Region Id를 사용해야만 된다.

    @NotNull
    private Category category;

    private String disposalDay;

    private String disposalTime;

    // 받을때 엔티티로 변환하자! (지역이 실제로 있는지는 Service 계층에서 먼저 확인한다)
    public DisposalSchedule toEntity() {
        return DisposalSchedule.createSchedule
                (this.regionId, this.category, this.disposalDay, this.disposalTime);
    }

}
