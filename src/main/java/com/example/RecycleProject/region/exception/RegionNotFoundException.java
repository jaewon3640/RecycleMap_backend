package com.example.RecycleProject.region.exception;

import com.example.RecycleProject.common.exception.BusinessException;
import com.example.RecycleProject.common.exception.ErrorCode;

// 지역을 찾을 수 없을 때
public class RegionNotFoundException extends BusinessException {
    public RegionNotFoundException() {
        super(ErrorCode.REGION_NOT_FOUND);
    }

    public RegionNotFoundException(String message, Throwable cause) {
        super(ErrorCode.REGION_NOT_FOUND, message, cause);
    }

    public RegionNotFoundException(Throwable cause) {
        super(ErrorCode.REGION_NOT_FOUND, cause);
    }

    public RegionNotFoundException(String message) {
        super(ErrorCode.REGION_NOT_FOUND, message);
    }
}
