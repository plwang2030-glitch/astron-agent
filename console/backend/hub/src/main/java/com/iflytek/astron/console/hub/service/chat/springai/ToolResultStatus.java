package com.iflytek.astron.console.hub.service.chat.springai;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import org.apache.commons.lang3.StringUtils;

final class ToolResultStatus {
    private ToolResultStatus() {}

    static boolean isSuccessful(String content) {
        if (StringUtils.isBlank(content)) {
            return false;
        }
        try {
            Object parsed = JSON.parse(content);
            if (parsed instanceof JSONObject object && StringUtils.isNotBlank(object.getString("error"))) {
                return false;
            }
        } catch (RuntimeException ignored) {
            // Non-JSON text is a normal successful result for many existing tools.
        }
        return true;
    }
}
