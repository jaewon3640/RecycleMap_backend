package com.example.RecycleProject.catalog.internal.controller;

import com.example.RecycleProject.catalog.WasteTypeView;
import com.example.RecycleProject.catalog.internal.service.WasteTypeService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** GET /api/waste-types → [{id, code, name}] (계약 §4 보조 조회) */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/waste-types")
public class WasteTypeController {

    private final WasteTypeService wasteTypeService;

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<WasteTypeView>> wasteTypes() {
        return ResponseEntity.ok(wasteTypeService.findAll());
    }
}
