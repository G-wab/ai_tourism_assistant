package org.example.traveljavaserver.common;

/** 同参数行程正在其他请求中生成，等待超时后由 GlobalExceptionHandler 返回 HTTP 409。 */
public class RecommendBusyException extends RuntimeException {
    public RecommendBusyException(String message) {
        super(message);
    }
}
