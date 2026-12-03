package com.jeang.courselendbackend.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.jeang.courselendbackend.common.BizException;
import com.jeang.courselendbackend.common.ResultCode;
import com.jeang.courselendbackend.entity.Output;
import com.jeang.courselendbackend.entity.OutputItem;
import com.jeang.courselendbackend.mapper.OutputItemMapper;
import com.jeang.courselendbackend.mapper.OutputMapper;
import com.jeang.courselendbackend.vo.OutputDetailVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class OutputService {

    private final OutputMapper outputMapper;
    private final OutputItemMapper outputItemMapper;

    public List<Output> listByVideo(Long videoId) {
        return outputMapper.selectList(Wrappers.<Output>lambdaQuery()
                .eq(Output::getVideoId, videoId)
                .orderByDesc(Output::getId));
    }

    public OutputDetailVO detail(Long id) {
        Output output = outputMapper.selectById(id);
        if (output == null) {
            throw new BizException(ResultCode.NOT_FOUND, "产出不存在");
        }
        OutputDetailVO vo = new OutputDetailVO();
        vo.setOutput(output);
        vo.setItems(outputItemMapper.selectList(Wrappers.<OutputItem>lambdaQuery()
                .eq(OutputItem::getOutputId, id)
                .orderByAsc(OutputItem::getId)));
        return vo;
    }
}
