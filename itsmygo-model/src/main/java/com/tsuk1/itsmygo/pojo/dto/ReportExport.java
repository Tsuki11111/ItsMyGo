package com.tsuk1.itsmygo.pojo.dto;

/** 导出结果：文件名、Content-Type 与文件字节。 */
public record ReportExport(String filename, String contentType, byte[] content) {
}
