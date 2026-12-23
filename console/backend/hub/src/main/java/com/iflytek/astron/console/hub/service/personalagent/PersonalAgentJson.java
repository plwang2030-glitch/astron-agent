package com.iflytek.astron.console.hub.service.personalagent;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.alibaba.fastjson2.JSONWriter;
import com.iflytek.astron.console.commons.constant.ResponseEnum;
import com.iflytek.astron.console.commons.exception.BusinessException;
import org.apache.commons.lang3.StringUtils;

final class PersonalAgentJson {
    private PersonalAgentJson() {
    }

    static String optional(String value) {
        if (StringUtils.isBlank(value)) {
            return null;
        }
        try {
            Object parsed = JSON.parse(value);
            return JSON.toJSONString(parsed, JSONWriter.Feature.MapSortField);
        } catch (RuntimeException e) {
            throw new BusinessException(ResponseEnum.PARAMETER_ERROR);
        }
    }

    static String requiredObject(String value) {
        if (StringUtils.isBlank(value)) {
            throw new BusinessException(ResponseEnum.PARAMETER_ERROR);
        }
        try {
            JSONObject object = JSON.parseObject(value);
            if (object == null) {
                throw new BusinessException(ResponseEnum.PARAMETER_ERROR);
            }
            return JSON.toJSONString(object, JSONWriter.Feature.MapSortField);
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new BusinessException(ResponseEnum.PARAMETER_ERROR);
        }
    }
}
