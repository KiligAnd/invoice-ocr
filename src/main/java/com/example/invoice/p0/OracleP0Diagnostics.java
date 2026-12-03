package com.example.invoice.p0;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * P0阶段 Oracle 连通性与环境五查诊断（仅 ocr.p0-diagnose=true 时注册，平时零影响）
 * 五查：①数据库版本（定主键策略 11g=SEQUENCE）②字符集（必须AL32UTF8 否则泰文/土语提示词乱码）
 *      ③OCR_前缀对象冲突扫描（共享ERPTEST schema防撞车）④建表权限冒烟（含CLOB列）
 *      ⑤可选全量DDL执行（ocr.p0-ddl=true 时执行 db/oracle/ocr_schema.sql）
 * 使用原生DriverManager按候选service探测连接 不配置Spring DataSource 不影响现有无DB运行模式
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "ocr", name = "p0-diagnose", havingValue = "true")
public class OracleP0Diagnostics implements CommandLineRunner {

    private static final String DDL_PATH = "db/oracle/ocr_schema.sql";

    @Value("${ocr.oracle.host}")
    private String host;
    @Value("${ocr.oracle.port}")
    private int port;
    @Value("${ocr.oracle.user}")
    private String user;
    @Value("${ocr.oracle.password}")
    private String password;
    @Value("${ocr.oracle.services}")
    private String services;
    @Value("${ocr.p0-ddl:false}")
    private boolean applyDdl;

    @Override
    public void run(String... args) {
        log.info("================ P0 Oracle 五查诊断开始 host={}:{} user={} ================", host, port, user);
        try {
            Class.forName("oracle.jdbc.OracleDriver");
        } catch (ClassNotFoundException e) {
            log.error("[失败] ojdbc驱动未加载: {}", e.getMessage());
            return;
        }
        String url = probeConnect();
        if (url == null) {
            log.error("[连通失败] 所有候选service均不可达 请确认: ①网络/防火墙放通1521 ②真实service名(可让DBA执行 lsnrctl status 查看) "
                    + "③通过环境变量 ORACLE_SERVICES 补充候选后重试");
            return;
        }
        try (Connection conn = DriverManager.getConnection(url, user, password)) {
            log.info("[连通成功] 已建立会话 url={}", url);
            check1Version(conn);
            check2Charset(conn);
            check3Conflict(conn);
            check4CreatePrivilege(conn);
            check5OptionalDdl(conn);
            log.info("================ P0 Oracle 五查诊断结束 ================");
        } catch (SQLException e) {
            log.error("[诊断中断] SQL异常 errorCode={} message={}", e.getErrorCode(), e.getMessage());
        }
    }

    /** 连接探测：逐个候选service尝试 service形式(//host:port/svc) 与 SID形式(host:port:sid) */
    private String probeConnect() {
        DriverManager.setLoginTimeout(12);
        String[] candidates = services.split(",");
        for (String svc : candidates) {
            String s = svc.trim();
            if (s.isEmpty()) {
                continue;
            }
            String[] urls = {
                    "jdbc:oracle:thin:@//" + host + ":" + port + "/" + s,
                    "jdbc:oracle:thin:@" + host + ":" + port + ":" + s
            };
            for (String url : urls) {
                try {
                    DriverManager.getConnection(url, user, password).close();
                    return url;
                } catch (SQLException e) {
                    log.info("[探测] {} -> ORA-{} {}", url, e.getErrorCode(), e.getMessage().split("\n")[0]);
                }
            }
        }
        return null;
    }

    /** 查1 数据库版本 */
    private void check1Version(Connection conn) {
        String banner = null;
        String[] sqls = {
                "SELECT BANNER FROM v$version WHERE BANNER LIKE 'Oracle%'",
                "SELECT BANNER FROM product_component_version WHERE BANNER LIKE 'Oracle%'"
        };
        for (String sql : sqls) {
            try (PreparedStatement ps = conn.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    banner = rs.getString(1);
                    break;
                }
            } catch (SQLException ignored) {
                // 无权限则尝试下一视图
            }
        }
        if (banner == null) {
            log.warn("[查1/5-版本] 无法读取版本视图(v$version/product_component_version均无权限) 请让DBA执行 SELECT * FROM v$version");
            return;
        }
        log.info("[查1/5-版本] {}", banner);
        if (banner.contains("11g")) {
            log.info("[查1/5-结论] 11g：DDL已按SEQUENCE取号方案设计 兼容无需调整");
        } else if (banner.contains("12c") || banner.contains("18c") || banner.contains("19c")
                || banner.contains("21c") || banner.contains("23")) {
            log.info("[查1/5-结论] 12c+：IDENTITY可用 但统一沿用SEQUENCE方案保持一致 兼容无需调整");
        }
    }

    /** 查2 字符集（泰文/土耳其语/越南语提示词的硬前提） */
    private void check2Charset(Connection conn) {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT PARAMETER, VALUE FROM nls_database_parameters "
                        + "WHERE PARAMETER IN ('NLS_CHARACTERSET','NLS_NCHAR_CHARACTERSET')");
             ResultSet rs = ps.executeQuery()) {
            String dbCs = null;
            String ncharCs = null;
            while (rs.next()) {
                if ("NLS_CHARACTERSET".equals(rs.getString(1))) {
                    dbCs = rs.getString(2);
                } else {
                    ncharCs = rs.getString(2);
                }
            }
            log.info("[查2/5-字符集] NLS_CHARACTERSET={} NLS_NCHAR_CHARACTERSET={}", dbCs, ncharCs);
            if ("AL32UTF8".equalsIgnoreCase(dbCs)) {
                log.info("[查2/5-结论] PASS 库字符集为AL32UTF8 中文/泰文/土语提示词可直接存储");
            } else {
                log.warn("[查2/5-结论] 高风险：库字符集非AL32UTF8 泰文/土耳其语/越南语提示词将无法存储(中文不受影响)。"
                        + "处置选项：①申请字符集迁移为AL32UTF8(影响全库需DBA评估) ②提示词字段改NCLOB+代码层NVARCHAR2适配 "
                        + "③泰文等多字节国家提示词降级为英文描述。P1开工前必须拍板");
            }
        } catch (SQLException e) {
            log.warn("[查2/5-字符集] 查询失败 ORA-{} {}", e.getErrorCode(), e.getMessage());
        }
    }

    /** 查3 OCR_前缀对象冲突扫描（共享schema防撞车） */
    private void check3Conflict(Connection conn) {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT OBJECT_NAME, OBJECT_TYPE FROM user_objects WHERE OBJECT_NAME LIKE 'OCR\\_%' ESCAPE '\\' ORDER BY OBJECT_NAME");
             ResultSet rs = ps.executeQuery()) {
            List<String> found = new ArrayList<>();
            while (rs.next()) {
                found.add(rs.getString(1) + "(" + rs.getString(2) + ")");
            }
            if (found.isEmpty()) {
                log.info("[查3/5-冲突] PASS 当前schema下无OCR_前缀对象 无撞车风险");
            } else {
                log.warn("[查3/5-冲突] 发现{}个OCR_前缀对象: {} 若非本产品此前残留请人工确认归属后再执行DDL",
                        found.size(), found);
            }
        } catch (SQLException e) {
            log.warn("[查3/5-冲突] 查询失败 ORA-{} {}", e.getErrorCode(), e.getMessage());
        }
    }

    /** 查4 建表权限冒烟：建含CLOB列的临时表 增查删全流程 */
    private void check4CreatePrivilege(Connection conn) {
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE OCR_P0_SMOKE (ID NUMBER(19), TXT CLOB, CREATED_AT TIMESTAMP DEFAULT SYSTIMESTAMP)");
            st.execute("INSERT INTO OCR_P0_SMOKE (ID, TXT) VALUES (1, 'P0冒烟-中文与CLOB写入验证')");
            try (ResultSet rs = st.executeQuery("SELECT TXT FROM OCR_P0_SMOKE WHERE ID = 1")) {
                String back = rs.next() ? rs.getString(1) : null;
                log.info("[查4/5-建表权限] PASS 建表/写入/读取CLOB成功 回读=\"{}\"", back);
            }
            st.execute("DROP TABLE OCR_P0_SMOKE");
            log.info("[查4/5-建表权限] 冒烟表已清理");
        } catch (SQLException e) {
            log.error("[查4/5-建表权限] FAIL ORA-{} {} 需DBA确认ERPTEST账号在其默认表空间有CREATE TABLE权限与配额",
                    e.getErrorCode(), e.getMessage());
        }
    }

    /** 查5 可选：全量执行DDL（ocr.p0-ddl=true） 按分号切分逐句执行 已存在(ORA-00955)自动跳过 */
    private void check5OptionalDdl(Connection conn) {
        if (!applyDdl) {
            log.info("[查5/5-DDL] 跳过（未开启ocr.p0-ddl） 前四查通过后置true执行全量建表");
            return;
        }
        try (InputStream in = new ClassPathResource(DDL_PATH).getInputStream()) {
            String sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            List<String> statements = splitStatements(sql);
            int ok = 0;
            int skip = 0;
            int fail = 0;
            try (Statement st = conn.createStatement()) {
                for (String s : statements) {
                    try {
                        st.execute(s);
                        ok++;
                        log.info("[查5/5-DDL] OK: {}", head(s));
                    } catch (SQLException e) {
                        if (e.getErrorCode() == 955) {
                            skip++;
                            log.info("[查5/5-DDL] 已存在跳过: {}", head(s));
                        } else {
                            fail++;
                            log.error("[查5/5-DDL] FAIL ORA-{} {} 语句: {}", e.getErrorCode(), e.getMessage().split("\n")[0], head(s));
                        }
                    }
                }
            }
            log.info("[查5/5-DDL] 执行完成 成功={} 跳过(已存在)={} 失败={}", ok, skip, fail);
        } catch (Exception e) {
            log.error("[查5/5-DDL] 脚本读取/执行异常: {}", e.getMessage());
        }
    }

    /** DDL脚本按分号切分 忽略注释行与空行 */
    private List<String> splitStatements(String sql) {
        List<String> list = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        for (String line : sql.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("--") || trimmed.isEmpty()) {
                continue;
            }
            sb.append(line).append('\n');
            if (trimmed.endsWith(";")) {
                String stmt = sb.toString().trim();
                list.add(stmt.substring(0, stmt.length() - 1));
                sb.setLength(0);
            }
        }
        if (!sb.toString().isBlank()) {
            list.add(sb.toString().trim());
        }
        return list;
    }

    /** 日志截断：只显示语句头部 */
    private String head(String s) {
        String one = s.replaceAll("\\s+", " ");
        return one.length() <= 60 ? one : one.substring(0, 60) + "...";
    }
}
