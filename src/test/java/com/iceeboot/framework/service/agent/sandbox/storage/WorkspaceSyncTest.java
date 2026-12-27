package com.iceeboot.framework.service.agent.sandbox.storage;

import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.config.agent.AgentProperties;
import org.apache.commons.compress.archivers.tar.*;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;

class WorkspaceSyncTest {
    private static byte[] archive(String name, byte type) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var tar = new TarArchiveOutputStream(bytes)) {
            tar.putArchiveEntry(new TarArchiveEntry("persistent/"));
            tar.closeArchiveEntry();
            var entry = new TarArchiveEntry(name, type);
            tar.putArchiveEntry(entry);
            tar.closeArchiveEntry();
        }
        return bytes.toByteArray();
    }

    @Test
    void rejectsPathEscapesLinksAndOversizedArchives() throws Exception {
        assertThat(WorkspaceArchive.sanitize(archive("persistent/data.txt", TarConstants.LF_NORMAL))).isNotEmpty();
        for (String name : new String[]{"persistent/../bad", "attachments/user", "persistent/a/../../x"}) {
            assertThatThrownBy(() -> WorkspaceArchive.sanitize(archive(name, TarConstants.LF_NORMAL)))
                    .isInstanceOf(IceeBootException.class);
        }
        for (byte type : new byte[]{TarConstants.LF_SYMLINK, TarConstants.LF_LINK, TarConstants.LF_FIFO}) {
            assertThatThrownBy(() -> WorkspaceArchive.sanitize(archive("persistent/link", type)))
                    .isInstanceOf(IceeBootException.class);
        }
        assertThatThrownBy(() -> WorkspaceArchive.sanitize(new byte[WorkspaceArchive.LIMIT + 1]))
                .isInstanceOf(IceeBootException.class);
    }

    private String key(String code, long agent, String release, String user, String session) {
        return WorkspaceSync.key(new WorkspaceSync.Scope(code, agent, release, user, session));
    }

    @Test
    void separatesUsersAgentsReleasesSessionsAndConnections() {
        var key = key("one", 1, "v1", "user", "session");
        assertThat(key).doesNotContain("user", "session", "one").isNotIn(
                key("two", 1, "v1", "user", "session"),
                key("one", 2, "v1", "user", "session"),
                key("one", 1, "v2", "user", "session"),
                key("one", 1, "v1", "other", "session"),
                key("one", 1, "v1", "user", "other"));
        var properties = new AgentProperties();
        var sync = new WorkspaceSync(properties, Optional.empty());
        assertThat(sync.enabled("one")).isFalse();
        properties.getSandboxStorage().getConnections().add("one");
        assertThatThrownBy(() -> sync.enabled("one")).isInstanceOf(IceeBootException.class);
    }
}
