package com.iceeboot.framework.service.oss.impl;

import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.common.service.oss.dto.OSSRequest;
import com.iceeboot.common.service.oss.dto.OSSResponse;
import com.iceeboot.common.service.oss.factory.OSSFactory;
import com.iceeboot.common.service.oss.service.OSSService;
import com.iceeboot.framework.entity.oss.OssBucketDO;
import com.iceeboot.framework.entity.oss.OssFileDO;
import com.iceeboot.framework.service.oss.IOssBucketService;
import com.iceeboot.framework.service.oss.IOssKeyService;
import com.iceeboot.framework.vo.oss.OssKeyVO;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class OssFileDeletionTest {
    @Test
    void partialFailureKeepsTheIndexAndAllowsRetryingTheOriginalBatch() {
        var buckets = mock(IOssBucketService.class);
        var keys = mock(IOssKeyService.class);
        var factory = mock(OSSFactory.class);
        var cloud = mock(OSSService.class);
        var service = spy(new OssFileServiceImpl(buckets, keys, factory));
        var bucket = new OssBucketDO();
        bucket.setKeyId(42L);
        when(buckets.getBucketByProviderAndName("sample", "files")).thenReturn(bucket);
        var credential = new OssKeyVO();
        credential.setRegion("sample-region");
        when(keys.getOssKeyById(42L)).thenReturn(credential);
        when(factory.getService("sample")).thenReturn(cloud);
        doReturn(file(1L, "files"), null).when(service).getById(1L);
        doReturn(file(2L, "files")).when(service).getById(2L);
        doReturn(file(3L, "missing"), file(3L, "files")).when(service).getById(3L);
        doReturn(true).when(service).removeById(anyLong());
        when(cloud.deleteFile(any(OSSRequest.class)))
                .thenReturn(Mono.just(OSSResponse.success()), Mono.just(OSSResponse.failure("denied", "denied")),
                        Mono.just(OSSResponse.success()), Mono.just(OSSResponse.success()));

        var batch = List.of(1L, 2L, 3L);
        assertThatThrownBy(() -> service.deleteFile(batch))
                .isInstanceOf(IceeBootException.class).hasMessageContaining("[2, 3]");
        verify(service).removeById(1L);
        verify(service, never()).removeById(2L);
        verify(service, never()).removeById(3L);

        assertThat(service.deleteFile(batch)).isTrue();
        verify(service).removeById(1L);
        verify(service).removeById(2L);
        verify(service).removeById(3L);
        verify(cloud, times(4)).deleteFile(argThat(request -> "sample-region".equals(request.getRegion())));
    }

    private OssFileDO file(long id, String bucket) {
        var file = new OssFileDO();
        file.setId(id);
        file.setFileName("file-" + id);
        file.setProvider("sample");
        file.setBucketName(bucket);
        return file;
    }
}
