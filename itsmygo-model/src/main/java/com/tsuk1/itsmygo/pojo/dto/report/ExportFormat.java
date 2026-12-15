package com.tsuk1.itsmygo.pojo.dto.report;

import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;

/** 报表导出格式。 */
public enum ExportFormat {

    CSV("csv", "text/csv;charset=UTF-8"),
    XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final String extension;
    private final String contentType;

    ExportFormat(String extension, String contentType) {
        this.extension = extension;
        this.contentType = contentType;
    }

    public String extension() {
        return extension;
    }

    public String contentType() {
        return contentType;
    }

    public static ExportFormat fromCode(String code) {
        for (ExportFormat format : values()) {
            if (format.extension.equalsIgnoreCase(code)) {
                return format;
            }
        }
        throw new BizException(ResultCode.BAD_REQUEST, "不支持的导出格式：" + code);
    }
}
