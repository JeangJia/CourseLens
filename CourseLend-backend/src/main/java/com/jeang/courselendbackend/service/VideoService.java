package com.jeang.courselendbackend.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jeang.courselendbackend.common.BizException;
import com.jeang.courselendbackend.common.PageResult;
import com.jeang.courselendbackend.common.ResultCode;
import com.jeang.courselendbackend.config.CourseLendProperties;
import com.jeang.courselendbackend.dto.AuthorizationRequest;
import com.jeang.courselendbackend.dto.VideoLinkRequest;
import com.jeang.courselendbackend.entity.CopyrightRecord;
import com.jeang.courselendbackend.entity.KnowledgePoint;
import com.jeang.courselendbackend.entity.Video;
import com.jeang.courselendbackend.mapper.CopyrightRecordMapper;
import com.jeang.courselendbackend.mapper.KnowledgePointMapper;
import com.jeang.courselendbackend.mapper.VideoMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class VideoService {

    private final VideoMapper videoMapper;
    private final CopyrightRecordMapper copyrightRecordMapper;
    private final KnowledgePointMapper knowledgePointMapper;
    private final CourseLendProperties properties;
    private final MediaPipelineService mediaPipelineService;

    public PageResult<Video> page(long current, long size, String keyword) {
        Page<Video> page = new Page<>(current, size);
        Page<Video> result = videoMapper.selectPage(page, Wrappers.<Video>lambdaQuery()
                .like(StringUtils.hasText(keyword), Video::getTitle, keyword)
                .orderByDesc(Video::getId));
        return PageResult.of(result);
    }

    public Video getById(Long id) {
        Video video = videoMapper.selectById(id);
        if (video == null) {
            throw new BizException(ResultCode.VIDEO_NOT_FOUND);
        }
        return video;
    }

    /**
     * 上传文件：本阶段只落盘 + 建档，音轨信息等接入 Python /probe 后再补。
     */
    @Transactional
    public Video upload(MultipartFile file, String title, Long userId) {
        if (file == null || file.isEmpty()) {
            throw new BizException(ResultCode.BAD_REQUEST, "上传文件为空");
        }
        String originalName = StringUtils.hasText(file.getOriginalFilename())
                ? file.getOriginalFilename() : "unnamed";
        String ext = originalName.contains(".")
                ? originalName.substring(originalName.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
        String storedName = UUID.randomUUID().toString().replace("-", "") + (ext.isEmpty() ? "" : "." + ext);

        Path dir = Paths.get(properties.getUploadDir()).toAbsolutePath().normalize();
        try {
            Files.createDirectories(dir);
            file.transferTo(dir.resolve(storedName));
        } catch (IOException e) {
            log.error("保存上传文件失败", e);
            throw new BizException(ResultCode.FILE_UPLOAD_FAILED);
        }

        Video video = new Video();
        video.setTitle(StringUtils.hasText(title) ? title : originalName);
        video.setSourceType("UPLOAD");
        video.setFilePath(storedName);
        video.setFormat(ext.isEmpty() ? null : ext);
        video.setSizeBytes(file.getSize());
        video.setHasAudio(false);
        video.setStatus("REGISTERED");
        video.setCreatedBy(userId);
        videoMapper.insert(video);

        // 上传动作本身即用户的授权声明，登记一条记录，保证后续可追溯
        upsertAuthorization(video.getId(), "SELF_RECORDED",
                "上传时由用户声明拥有该视频的使用权", null, userId);

        // 探测失败不阻断上传：降级为 REGISTERED，后续可手动重试
        try {
            mediaPipelineService.probeAndUpdate(video);
        } catch (Exception e) {
            log.warn("上传后元信息探测失败，降级保存 videoId={}: {}", video.getId(), e.getMessage());
        }

        return videoMapper.selectById(video.getId());
    }

    /**
     * 手动重新探测（AI 服务恢复后补齐时长/音轨信息）。
     */
    public Video probe(Long id) {
        return mediaPipelineService.probeAndUpdate(getById(id));
    }

    /**
     * 保存术语表（逗号分隔），作为语音识别的偏置词。
     */
    public Video updateGlossary(Long id, String glossary) {
        Video video = getById(id);
        String trimmed = glossary == null ? null : glossary.trim();
        video.setGlossary(trimmed == null || trimmed.isEmpty() ? null : trimmed);
        videoMapper.updateById(video);
        return videoMapper.selectById(id);
    }

    /**
     * 链接登记：只记录元信息与授权声明，不解析、不下载视频流。
     */
    @Transactional
    public Video registerLink(VideoLinkRequest request, Long userId) {
        Video video = new Video();
        video.setTitle(request.getTitle());
        video.setSourceType("LINK");
        video.setSourceUrl(request.getSourceUrl());
        video.setDurationMs(request.getDurationMs());
        video.setHasAudio(true);
        video.setStatus("REGISTERED");
        video.setCreatedBy(userId);
        videoMapper.insert(video);

        upsertAuthorization(video.getId(), request.getLicenseType(), request.getLicenseNote(), null, userId);
        return videoMapper.selectById(video.getId());
    }

    @Transactional
    public CopyrightRecord authorize(Long videoId, AuthorizationRequest request, Long userId) {
        getById(videoId);
        upsertAuthorization(videoId, request.getLicenseType(), request.getLicenseNote(),
                request.getEvidencePath(), userId);
        return copyrightRecordMapper.selectOne(Wrappers.<CopyrightRecord>lambdaQuery()
                .eq(CopyrightRecord::getVideoId, videoId));
    }

    public CopyrightRecord getAuthorization(Long videoId) {
        return copyrightRecordMapper.selectOne(Wrappers.<CopyrightRecord>lambdaQuery()
                .eq(CopyrightRecord::getVideoId, videoId));
    }

    public List<KnowledgePoint> knowledgePoints(Long videoId) {
        getById(videoId);
        return knowledgePointMapper.selectList(Wrappers.<KnowledgePoint>lambdaQuery()
                .eq(KnowledgePoint::getVideoId, videoId)
                .orderByAsc(KnowledgePoint::getOrderNo));
    }

    private void upsertAuthorization(Long videoId, String licenseType, String note,
                                     String evidencePath, Long userId) {
        CopyrightRecord record = getAuthorization(videoId);
        if (record == null) {
            record = new CopyrightRecord();
            record.setVideoId(videoId);
            record.setLicenseType(licenseType);
            record.setLicenseNote(note);
            record.setEvidencePath(evidencePath);
            record.setConfirmedBy(userId);
            copyrightRecordMapper.insert(record);
        } else {
            record.setLicenseType(licenseType);
            record.setLicenseNote(note);
            record.setEvidencePath(evidencePath);
            record.setConfirmedBy(userId);
            copyrightRecordMapper.updateById(record);
        }
    }
}
