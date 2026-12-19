package com.example.RecycleProject.feedback.internal.service;

import com.example.RecycleProject.board.internal.dto.BoardReplyDTO;
import com.example.RecycleProject.feedback.internal.dto.FeedbackReplyDTO;
import com.example.RecycleProject.board.internal.domain.BoardStatus;
import com.example.RecycleProject.board.internal.repository.BoardReplyRepository;
import com.example.RecycleProject.feedback.internal.repository.FeedbackReplyRepository;
import com.example.RecycleProject.feedback.internal.repository.FeedbackRepository;
import com.example.RecycleProject.feedback.internal.domain.Feedback;
import com.example.RecycleProject.feedback.internal.domain.FeedbackReply;
import com.example.RecycleProject.feedback.internal.exception.FeedbackNotFoundException;
import com.example.RecycleProject.common.exception.ReplyNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
@Slf4j

/*
        1. Feedback 답변
        2. Feedback 삭제
        3. Feedback 수정
        4. Feedback 조회(최신순으로 조회)
     */

public class FeedbackReplyService {

    private final FeedbackRepository feedbackRepository;
    private final FeedbackReplyRepository feedbackReplyRepository;

    @Transactional
    public Long register(Long feedbackId, FeedbackReplyDTO.Request dto) {

        Feedback feedback = feedbackRepository.findById(feedbackId)
                .orElseThrow(() -> new FeedbackNotFoundException("해당하는 피드백을 찾을수 없습니다."));

        FeedbackReply entity = dto.toEntity(feedback);

        FeedbackReply save = feedbackReplyRepository.save(entity);

        return save.getId();
    }

    @Transactional
    public void delete(Long feedbackReplyId) {
        FeedbackReply feedbackReply = feedbackReplyRepository.findById(feedbackReplyId)
                .orElseThrow(() -> new ReplyNotFoundException("해당하는 답변을 찾을수 없습니다."));

        Feedback feedback = feedbackReply.getFeedback();

        feedbackReplyRepository.delete(feedbackReply);

    }

    @Transactional
    public void update(Long feedbackReplyId, FeedbackReplyDTO.Request dto) {


        FeedbackReply feedbackReply = feedbackReplyRepository.findById(feedbackReplyId)
                .orElseThrow(() -> new ReplyNotFoundException("해당하는 답변을 찾을수 없습니다."));

        feedbackReply.update(dto.getContent(), dto.getAuthorName());
    }

    public List<FeedbackReplyDTO.Response> getFeedbackReplyList(Long feedbackId){

        Feedback feedback = feedbackRepository.findById(feedbackId)
                .orElseThrow(() -> new FeedbackNotFoundException("해당 피드백을 찾을수 없습니다"));


        return feedbackReplyRepository.findByFeedbackIdOrderByCreatedAtDesc(feedbackId)
                .stream()
                .map(feedbackReply -> new FeedbackReplyDTO.Response(feedbackReply))
                .collect(Collectors.toList());
    }
}
