package com.jeang.courselendbackend.vo;

import com.jeang.courselendbackend.entity.Output;
import com.jeang.courselendbackend.entity.OutputItem;
import lombok.Data;

import java.util.List;

@Data
public class OutputDetailVO {

    private Output output;

    private List<OutputItem> items;
}
