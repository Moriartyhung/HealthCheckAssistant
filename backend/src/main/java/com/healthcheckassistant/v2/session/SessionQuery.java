package com.healthcheckassistant.v2.session;
import java.time.LocalDate;
/** Validated query values; no SQL fragments supplied by callers. */
public record SessionQuery(String status, String versionCode, LocalDate from, LocalDate to, int page, int size, boolean preview,
        String sessionCode) {
    public SessionQuery(String status,String versionCode,LocalDate from,LocalDate to,int page,int size,boolean preview) {
        this(status,versionCode,from,to,page,size,preview,null);
    }
}
