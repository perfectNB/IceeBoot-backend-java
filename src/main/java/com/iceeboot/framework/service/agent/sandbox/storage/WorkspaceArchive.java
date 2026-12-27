package com.iceeboot.framework.service.agent.sandbox.storage;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import org.apache.commons.compress.archivers.tar.*;

import java.io.*;
import java.util.HashSet;

/** 不在宿主机解包。只重建 persistent 下的普通文件和目录，丢弃原始属主和权限。 */
final class WorkspaceArchive {
    static final int LIMIT = 8 * 1024 * 1024;
    private WorkspaceArchive() {}

    static byte[] read(InputStream input) throws IOException {
        byte[] bytes = input.readNBytes(LIMIT + 1);
        if (bytes.length > LIMIT) throw invalid();
        return bytes;
    }

    static byte[] sanitize(byte[] source) throws IOException {
        if (source.length < 1536 || source.length > LIMIT) throw invalid();
        var output = new ByteArrayOutputStream();
        var names = new HashSet<String>();
        try (var input = new TarArchiveInputStream(new ByteArrayInputStream(source));
             var archive = new TarArchiveOutputStream(output)) {
            archive.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            for (TarArchiveEntry entry; (entry = input.getNextEntry()) != null;) {
                String name = entry.getName();
                if (entry.isDirectory() != name.endsWith("/") || !name.startsWith("persistent/") || name.contains("\\") || name.contains("//")
                        || name.chars().anyMatch(Character::isISOControl) || name.length() > 512
                        || !names.add(name) || names.size() > 256 || !entry.isCheckSumOK()
                        || entry.isSparse() || entry.isLink() || entry.isSymbolicLink()
                        || entry.getLinkFlag() != TarConstants.LF_DIR && entry.getLinkFlag() != TarConstants.LF_NORMAL
                            && entry.getLinkFlag() != TarConstants.LF_OLDNORM
                        || entry.getSize() < 0 || entry.getSize() > LIMIT - output.size()) throw invalid();
                for (String part : name.split("/")) if (part.equals("..") || part.equals(".")) throw invalid();
                var clean = new TarArchiveEntry(name);
                clean.setMode(entry.isDirectory() ? 0700 : 0600);
                clean.setSize(entry.getSize());
                archive.putArchiveEntry(clean);
                input.transferTo(archive);
                archive.closeArchiveEntry();
            }
        }
        if (!names.contains("persistent/") || output.size() > LIMIT) throw invalid();
        return output.toByteArray();
    }

    private static IceeBootException invalid() {
        return new IceeBootException(ResponseMessage.Agent.SANDBOX_ARCHIVE_INVALID);
    }
}
