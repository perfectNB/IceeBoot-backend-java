package com.iceeboot.framework.service.agent.sandbox.storage;

import com.aliyun.oss.*;
import com.iceeboot.config.agent.AgentProperties;
import io.minio.*;
import io.minio.errors.ErrorResponseException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.ByteArrayInputStream;
import java.util.concurrent.TimeUnit;

/** 专用私有桶，不签发下载链接，也不把对象存储凭据传给模型或沙箱。 */
@Configuration(proxyBeanMethods = false)
class WorkspaceStores {
    @Bean(destroyMethod = "shutdown")
    @ConditionalOnProperty(prefix = "iceeboot.agent.sandbox-storage", name = "provider", havingValue = "aliyun")
    AliyunStore aliyunWorkspaceStore(AgentProperties properties) {
        var config = properties.getSandboxStorage();
        var options = new ClientBuilderConfiguration();
        options.setConnectionTimeout(5000);
        options.setSocketTimeout(15000);
        options.setMaxErrorRetry(1);
        var client = new OSSClientBuilder().build(config.getEndpoint(), config.getAccessKeyId(),
                config.getAccessKeySecret(), options);
        return new AliyunStore(client, config.getBucket());
    }

    static final class AliyunStore implements WorkspaceStore {
        private final OSS client;
        private final String bucket;

        AliyunStore(OSS client, String bucket) {
            this.client = client;
            this.bucket = bucket;
        }

        public void shutdown() { client.shutdown(); }

        @Override public byte[] read(String key) throws Exception {
            try (var object = client.getObject(bucket, key)) {
                return WorkspaceArchive.read(object.getObjectContent());
            } catch (OSSException error) {
                if ("NoSuchKey".equals(error.getErrorCode())) return null;
                throw error;
            }
        }

        @Override public void write(String key, byte[] archive) {
            client.putObject(bucket, key, new ByteArrayInputStream(archive));
        }
    }

    @Bean
    @ConditionalOnProperty(prefix = "iceeboot.agent.sandbox-storage", name = "provider", havingValue = "minio")
    WorkspaceStore minioWorkspaceStore(AgentProperties properties) {
        var config = properties.getSandboxStorage();
        var http = new okhttp3.OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS)
                .followRedirects(false).followSslRedirects(false).build();
        var client = MinioClient.builder().endpoint(config.getEndpoint()).httpClient(http)
                .credentials(config.getAccessKeyId(), config.getAccessKeySecret()).build();
        return new WorkspaceStore() {
            @Override public byte[] read(String key) throws Exception {
                var request = GetObjectArgs.builder().bucket(config.getBucket()).object(key).build();
                try (var stream = client.getObject(request)) {
                    return WorkspaceArchive.read(stream);
                } catch (ErrorResponseException error) {
                    if ("NoSuchKey".equals(error.errorResponse().code())) return null;
                    throw error;
                }
            }

            @Override public void write(String key, byte[] archive) throws Exception {
                client.putObject(PutObjectArgs.builder().bucket(config.getBucket()).object(key)
                        .stream(new ByteArrayInputStream(archive), archive.length, -1).build());
            }
        };
    }
}
