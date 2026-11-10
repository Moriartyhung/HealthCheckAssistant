package com.healthcheckassistant.v2.scheduling.contract;
public final class SchedulerContractException extends RuntimeException {
 private final String status,code,path;
 public SchedulerContractException(String status,String code,String path){super(code);this.status=status;this.code=code;this.path=path;}
 public String status(){return status;} public String code(){return code;} public String path(){return path;}
}
