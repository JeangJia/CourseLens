package com.jeang.courselendbackend.controller;

import com.jeang.courselendbackend.common.PageResult;
import com.jeang.courselendbackend.common.Result;
import com.jeang.courselendbackend.dto.AuthorizationRequest;
import com.jeang.courselendbackend.dto.VideoGlossaryRequest;
import com.jeang.courselendbackend.dto.VideoLinkRequest;
import com.jeang.courselendbackend.entity.CopyrightRecord;
import com.jeang.courselendbackend.entity.KnowledgePoint;
import com.jeang.courselendbackend.entity.Output;
import com.jeang.courselendbackend.entity.TranscriptSentence;
import com.jeang.courselendbackend.entity.Video;
import com.jeang.courselendbackend.security.UserContext;
import com.jeang.courselendbackend.service.OutputService;
import com.jeang.courselendbackend.service.TaskService;
import com.jeang.courselendbackend.service.TranscriptService;
import com.jeang.courselendbackend.service.VideoService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * 视频接入：
 *  - 上传：真正落盘的文件
 *  - 链接：只登记来源与授权，不解析视频流
 */
@RestController
@RequestMapping("/api/videos")
@RequiredArgsConstructor
public class VideoController {

    private final VideoService videoService;
    private final OutputService outputService;
    private final TranscriptService transcriptService;
    private final TaskService taskService;

    @GetMapping
    public Result<PageResult<Video>> page(@RequestParam(defaultValue = "1") long current,
                                          @RequestParam(defaultValue = "10") long size,
                                          @RequestParam(required = false) String keyword) {
        return Result.ok(videoService.page(current, size, keyword));
    }

    @GetMapping("/{id}")
    public Result<Video> detail(@PathVariable Long id) {
        return Result.ok(videoService.getById(id));
    }

    @PostMapping("/upload")
    public Result<Video> upload(@RequestPart("file") MultipartFile file,
                                @RequestParam(required = false) String title) {
        return Result.ok(videoService.upload(file, title, UserContext.currentUserId()));
    }

    @PostMapping("/link")
    public Result<Video> link(@Valid @RequestBody VideoLinkRequest request) {
        return Result.ok(videoService.registerLink(request, UserContext.currentUserId()));
    }

    @PostMapping("/{id}/probe")
    public Result<Video> probe(@PathVariable Long id) {
        return Result.ok(videoService.probe(id));
    }

    @PostMapping("/{id}/authorization")
    public Result<CopyrightRecord> authorize(@PathVariable Long id,
                                             @Valid @RequestBody AuthorizationRequest request) {
        return Result.ok(videoService.authorize(id, request, UserContext.currentUserId()));
    }

    @GetMapping("/{id}/authorization")
    public Result<CopyrightRecord> authorization(@PathVariable Long id) {
        return Result.ok(videoService.getAuthorization(id));
    }

    @GetMapping("/{id}/knowledge-points")
    public Result<List<KnowledgePoint>> knowledgePoints(@PathVariable Long id) {
        return Result.ok(videoService.knowledgePoints(id));
    }

    @GetMapping("/{id}/outputs")
    public Result<List<Output>> outputs(@PathVariable Long id) {
        return Result.ok(outputService.listByVideo(id));
    }

    @GetMapping("/{id}/transcript")
    public Result<List<TranscriptSentence>> transcript(@PathVariable Long id) {
        return Result.ok(transcriptService.list(id));
    }

    /**
     * 保存术语表；可选清空逐字稿并重跑任务（用于纠正转写里的同音字）。
     */
    @PutMapping("/{id}/glossary")
    public Result<Video> updateGlossary(@PathVariable Long id,
                                        @RequestBody VideoGlossaryRequest request) {
        Video video = videoService.updateGlossary(id, request.getGlossary());

        if (Boolean.TRUE.equals(request.getRetranscribe())
                && StringUtils.hasText(video.getFilePath())) {
            transcriptService.clear(id);
            taskService.requeueLatestForVideo(id, true);
        }
        return Result.ok(video);
    }

    /**
     * 导入字幕（srt / vtt / txt）：转写不可用时的降级通道。
     * 导入成功后，该视频最近一个未完成任务会自动重新排队。
     */
    @PostMapping("/{id}/transcript")
    public Result<Map<String, Object>> importTranscript(@PathVariable Long id,
                                                        @RequestPart("file") MultipartFile file) {
        int count = transcriptService.importSubtitles(id, file);
        taskService.requeueLatestForVideo(id);
        return Result.ok(Map.of("sentences", count));
    }
}
