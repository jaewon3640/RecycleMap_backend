package com.example.RecycleProject.board.internal.controller;

import com.example.RecycleProject.board.internal.dto.BoardDTO;
import com.example.RecycleProject.board.internal.service.BoardService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/board")
@CrossOrigin(origins = "http://localhost:3000")
@Slf4j
public class BoardController {

    private final BoardService boardService;

    @PostMapping("/write")
    public ResponseEntity<Long> write(@RequestBody @Valid BoardDTO.Request request,
                                      @AuthenticationPrincipal Long userId) {
        if (userId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return ResponseEntity.ok(boardService.write(request, userId));
    }

    @GetMapping("/{id}")
    public ResponseEntity<BoardDTO.Response> getBoard(@PathVariable Long id) {
        log.info("게시글 상세 조회 요청 - ID: {}", id);
        BoardDTO.Response oneBoard = boardService.findOneBoard(id);
        log.info("조회된 게시글: Title={}, Author={}", oneBoard.getTitle(), oneBoard.getAuthorName());
        return ResponseEntity.ok(oneBoard);
    }

    @GetMapping
    public ResponseEntity<Page<BoardDTO.Response>> getAll(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ResponseEntity.ok(boardService.findAll(PageRequest.of(page, size)));
    }

    @GetMapping("/search")
    public ResponseEntity<Page<BoardDTO.Response>> search(
            @RequestParam String title,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        // 참고 page.of는 pageable 객체를 만든다.
        return ResponseEntity.ok(boardService.search(title, PageRequest.of(page, size)));
    }

    // [커서 페이징] lastId 미지정 시 최신부터, 이후엔 직전 응답의 마지막 id를 lastId로 전달
    @GetMapping("/cursor")
    public ResponseEntity<List<BoardDTO.Response>> getCursor(
            @RequestParam(required = false) Long lastId,
            @RequestParam(defaultValue = "10") int size) {
        return ResponseEntity.ok(boardService.findWithCursor(lastId, size));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteBoard(@PathVariable Long id,
                                            @AuthenticationPrincipal Long userId) {
        if (userId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        boardService.deleteBoard(id, userId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{boardId}")
    public ResponseEntity<Void> updateBoard(
            @PathVariable Long boardId,
            @AuthenticationPrincipal Long userId,
            @RequestBody @Valid BoardDTO.Request request) {
        if (userId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        boardService.updateBoard(boardId, userId, request);
        return ResponseEntity.ok().build();
    }
}
