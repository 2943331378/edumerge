package com.edumerge.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.edumerge.dto.StudyProfileRequest;
import com.edumerge.entity.Document;
import com.edumerge.enums.ExamTrack;
import com.edumerge.enums.StudyMode;
import com.edumerge.mapper.DocumentMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 学习档案服务 — mode / track / examDate 的读写
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StudyProfileService {

    private final DocumentMapper documentMapper;

    /** 读取文档的学习档案 */
    public Map<String, Object> getProfile(Long docId) {
        Document doc = documentMapper.selectById(docId);
        Map<String, Object> profile = new LinkedHashMap<>();
        if (doc == null) return profile;

        profile.put("docId", doc.getId());
        profile.put("studyMode", doc.getStudyMode() != null ? doc.getStudyMode() : "UNDERSTAND");
        profile.put("examTrack", doc.getExamTrack());
        profile.put("examDate", doc.getExamDate());
        profile.put("suggestedExamTrack", doc.getSuggestedExamTrack());
        profile.put("suggestedStudyMode", doc.getSuggestedStudyMode());
        profile.put("subjectType", doc.getSubjectType());
        return profile;
    }

    /** 更新文档的学习档案 */
    public void updateProfile(Long docId, StudyProfileRequest req) {
        LambdaUpdateWrapper<Document> wrapper = new LambdaUpdateWrapper<>();
        wrapper.eq(Document::getId, docId);

        if (req.getStudyMode() != null) {
            StudyMode mode = StudyMode.from(req.getStudyMode());
            wrapper.set(Document::getStudyMode, mode.name());

            // EXAM 模式校验: 必须有 examTrack
            if (mode == StudyMode.EXAM && req.getExamTrack() != null) {
                ExamTrack track = ExamTrack.from(req.getExamTrack());
                if (track != null) {
                    wrapper.set(Document::getExamTrack, track.name());
                }
            }
        }

        if (req.getExamTrack() != null) {
            ExamTrack track = ExamTrack.from(req.getExamTrack());
            if (track != null) {
                wrapper.set(Document::getExamTrack, track.name());
            }
        }

        if (req.getExamDate() != null) {
            try {
                wrapper.set(Document::getExamDate, LocalDate.parse(req.getExamDate()));
            } catch (Exception e) {
                log.warn("Invalid examDate format: {}", req.getExamDate());
            }
        }

        documentMapper.update(null, wrapper);
        log.info("StudyProfile updated: docId={}, mode={}, track={}", docId, req.getStudyMode(), req.getExamTrack());
    }
}
