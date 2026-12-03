package com.jeang.courselendbackend.controller;

import com.jeang.courselendbackend.common.BizException;
import com.jeang.courselendbackend.common.Result;
import com.jeang.courselendbackend.common.ResultCode;
import com.jeang.courselendbackend.entity.Output;
import com.jeang.courselendbackend.service.OutputService;
import com.jeang.courselendbackend.vo.OutputDetailVO;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

@RestController
@RequestMapping("/api/outputs")
@RequiredArgsConstructor
public class OutputController {

    private final OutputService outputService;

    @GetMapping("/{id}")
    public Result<OutputDetailVO> detail(@PathVariable Long id) {
        return Result.ok(outputService.detail(id));
    }

    /**
     * 下载导出文件（目前是 .pptx）。
     */
    @GetMapping("/{id}/download")
    public ResponseEntity<Resource> download(@PathVariable Long id) {
        OutputDetailVO detail = outputService.detail(id);
        Output output = detail.getOutput();
        if (!StringUtils.hasText(output.getFilePath())) {
            throw new BizException(ResultCode.NOT_FOUND, "该产出还没有导出文件");
        }

        Path path = Paths.get(output.getFilePath());
        if (!Files.exists(path)) {
            throw new BizException(ResultCode.NOT_FOUND, "导出文件已不存在");
        }

        String fileName = "slides-" + id + ".pptx";
        String encoded = URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20");

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encoded)
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(new FileSystemResource(path));
    }
}
