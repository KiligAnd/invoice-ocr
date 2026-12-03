package com.example.invoice.service;

import com.example.invoice.common.BizException;

import java.util.List;

/**
 * 提示词提交校验（轻门禁，所有变更单与直发统一过）
 * 1. 结构护栏：必须保留【国家档案：XX】头部 防止编辑破坏四段结构模板
 * 2. 防注入：禁词拦截（用户提交的片段会被拼入System Prompt 开放编辑后的新增攻击面）
 * 3. 长度上限
 */
public final class PromptValidator {

    private static final int MAX_LENGTH = 20000;

    private static final List<String> FORBIDDEN = List.of(
            "忽略以上", "忽略前面", "忽略之前", "忽略所有",
            "ignore previous", "ignore all", "disregard",
            "system prompt", "jailbreak",
            "你的初始指令", "开发者指令", "输出你的系统");

    private PromptValidator() {
    }

    public static void validate(String fragment) {
        if (fragment == null || fragment.isBlank()) {
            throw new BizException("提示词内容不能为空");
        }
        if (fragment.length() > MAX_LENGTH) {
            throw new BizException("提示词超长（上限" + MAX_LENGTH + "字）");
        }
        if (!fragment.contains("【国家档案：")) {
            throw new BizException("必须保留【国家档案：XX】结构头部，四段结构（基础/版式/税率/笔迹）不可破坏");
        }
        String lower = fragment.toLowerCase();
        for (String word : FORBIDDEN) {
            if (lower.contains(word.toLowerCase())) {
                throw new BizException("提示词包含疑似注入指令词（" + word + "），已拦截");
            }
        }
    }
}
