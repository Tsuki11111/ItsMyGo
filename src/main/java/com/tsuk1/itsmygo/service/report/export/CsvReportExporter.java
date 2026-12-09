package com.tsuk1.itsmygo.service.report.export;

import com.tsuk1.itsmygo.pojo.dto.report.ExportFormat;
import com.tsuk1.itsmygo.pojo.dto.report.ReportData;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * CSV 导出：UTF-8 BOM + 逗号分隔。
 *
 * <p>BOM 让 Excel 直接打开中文不乱码；文本字段做 CSV 注入防护
 * （以 = + - @ 开头的文本前面加单引号），数字字段（Long / BigDecimal）不受影响。</p>
 */
@Component
public class CsvReportExporter implements ReportExporter {

    private static final byte[] BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    private static final String LINE_END = "\r\n";

    @Override
    public ExportFormat format() {
        return ExportFormat.CSV;
    }

    @Override
    public byte[] write(ReportData data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            out.write(BOM);
            writeLine(out, data.headers());
            for (List<Object> row : data.rows()) {
                writeLine(out, row);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private void writeLine(ByteArrayOutputStream out, List<?> values) throws IOException {
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                line.append(',');
            }
            line.append(csv(values.get(i)));
        }
        line.append(LINE_END);
        out.write(line.toString().getBytes(StandardCharsets.UTF_8));
    }

    private String csv(Object value) {
        if (value == null) {
            return "";
        }
        String text = value instanceof String s && dangerous(s) ? "'" + s : String.valueOf(value);
        if (text.contains(",") || text.contains("\"")
                || text.contains("\n") || text.contains("\r")) {
            return "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text;
    }

    /** 防止 Excel 把文本当公式执行 */
    private boolean dangerous(String text) {
        if (text.isEmpty()) {
            return false;
        }
        char first = text.charAt(0);
        return first == '=' || first == '+' || first == '-' || first == '@'
                || first == '\t' || first == '\r';
    }
}
