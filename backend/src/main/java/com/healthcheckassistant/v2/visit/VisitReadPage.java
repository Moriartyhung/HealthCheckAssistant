package com.healthcheckassistant.v2.visit;

import com.healthcheckassistant.v2.common.V2ApiException;

public record VisitReadPage(int page,int size) {
    public VisitReadPage { if(page<0 || size<1 || size>100) throw V2ApiException.invalid(); }
    public static VisitReadPage parse(String page,String size) { return new VisitReadPage(value(page,0),value(size,20)); }
    public long offset() { return Math.multiplyExact((long)page,size); }
    private static int value(String raw,int fallback) {
        if(raw==null) return fallback;
        try {
            if(!raw.matches("0|[1-9][0-9]{0,9}")) throw V2ApiException.invalid();
            return Integer.parseInt(raw);
        } catch(NumberFormatException e) { throw V2ApiException.invalid(); }
    }
}
