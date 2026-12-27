package com.iceeboot.framework.service.agent.sandbox.storage;

/** 只接受后端生成的对象键。仅在确定对象不存在时返回 null。 */
public interface WorkspaceStore {
    byte[] read(String key) throws Exception;
    void write(String key, byte[] archive) throws Exception;
}
