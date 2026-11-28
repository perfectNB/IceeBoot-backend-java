package com.iceeboot.framework.service.oss.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.constant.SystemConstants;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.common.service.oss.dto.OSSRequest;
import com.iceeboot.common.service.oss.dto.OSSResponse;
import com.iceeboot.common.service.oss.factory.OSSFactory;
import com.iceeboot.common.service.oss.service.OSSService;
import com.iceeboot.framework.dto.create.oss.OssFileUploadDTO;
import com.iceeboot.framework.entity.oss.OssBucketDO;
import com.iceeboot.framework.entity.oss.OssFileDO;
import com.iceeboot.framework.mapper.oss.OssFileMapper;
import com.iceeboot.framework.query.oss.OssFileQuery;
import com.iceeboot.framework.service.oss.IOssBucketService;
import com.iceeboot.framework.service.oss.IOssFileService;
import com.iceeboot.framework.service.oss.IOssKeyService;
import com.iceeboot.framework.vo.oss.OssFileVO;
import com.iceeboot.framework.vo.oss.OssKeyVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * OSS文件服务实现类
 *
 * @author CodeIcee
 * @date 2025-09-12
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OssFileServiceImpl extends ServiceImpl<OssFileMapper, OssFileDO> implements IOssFileService {

    private final IOssBucketService ossBucketService;
    private final IOssKeyService ossKeyService;
    private final OSSFactory ossFactory;

    /**
     * 允许上传的文件扩展名白名单
     */
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            "jpg", "jpeg", "png", "gif", "bmp", "webp", "svg",
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
            "txt", "csv", "json", "xml",
            "zip", "rar", "7z", "gz", "tar",
            "mp3", "mp4", "avi", "mov", "wmv", "flv", "mkv",
            "woff", "woff2", "ttf", "otf"
    );

    /**
     * 禁止上传的危险扩展名
     */
    private static final Set<String> BLOCKED_EXTENSIONS = Set.of(
            "exe", "bat", "cmd", "sh", "ps1", "vbs", "js",
            "jsp", "jspx", "php", "asp", "aspx", "cgi", "pl",
            "war", "jar", "class", "dll", "so", "dylib",
            "html", "htm", "xhtml", "shtml", "htaccess"
    );

    @Override
    public IPage<OssFileVO> getFilePage(OssFileQuery query) {
        Page<OssFileDO> page = new Page<>(query.getPageNum(), query.getPageSize());
        LambdaQueryWrapper<OssFileDO> wrapper = new LambdaQueryWrapper<>();

        if (StringUtils.hasText(query.getKeyword())) {
            wrapper.like(OssFileDO::getFileName, query.getKeyword())
                    .or()
                    .like(OssFileDO::getOriginalName, query.getKeyword());
        }
        if (StringUtils.hasText(query.getFileName())) {
            wrapper.like(OssFileDO::getFileName, query.getFileName());
        }
        if (StringUtils.hasText(query.getOriginalName())) {
            wrapper.like(OssFileDO::getOriginalName, query.getOriginalName());
        }
        if (StringUtils.hasText(query.getFileType())) {
            wrapper.eq(OssFileDO::getFileType, query.getFileType());
        }
        if (StringUtils.hasText(query.getProvider())) {
            wrapper.eq(OssFileDO::getProvider, query.getProvider());
        }
        if (StringUtils.hasText(query.getBucketName())) {
            wrapper.eq(OssFileDO::getBucketName, query.getBucketName());
        }
        if (StringUtils.hasText(query.getStatus())) {
            wrapper.eq(OssFileDO::getStatus, query.getStatus());
        }

        wrapper.orderByDesc(OssFileDO::getCreateTime);

        IPage<OssFileDO> result = this.page(page, wrapper);

        // 转换为VO
        Page<OssFileVO> voPage = new Page<>(result.getCurrent(), result.getSize(), result.getTotal());
        List<OssFileVO> voList = result.getRecords().stream().map(this::convertToVO).collect(Collectors.toList());
        voPage.setRecords(voList);

        return voPage;
    }

    @Override
    public OssFileVO getFileById(Long id) {
        OssFileDO file = this.getById(id);
        return file != null ? convertToVO(file) : null;
    }

    @Override
    public OssFileVO uploadFile(OssFileUploadDTO dto) {
        try {
            MultipartFile file = dto.getFile();

            // 校验文件类型
            String originalFilename = file.getOriginalFilename();
            String fileExtension = getFileExtension(originalFilename);
            validateFileExtension(fileExtension, originalFilename);

            // 获取密钥信息
            OssKeyVO ossKey = ossKeyService.getOssKeyById(dto.getKeyId());
            if (ossKey == null) {
                throw new IceeBootException("密钥不存在");
            }

            // 验证供应商是否匹配
            if (!dto.getProvider().equals(ossKey.getOssProvider())) {
                throw new IceeBootException("供应商与密钥不匹配");
            }

            // 生成文件名
            String fileName = generateFileName(dto.getPathPrefix(), fileExtension);

            // 计算文件MD5
            String fileMd5 = calculateMD5(file.getBytes());

            // 检查是否已存在相同MD5的文件
            OssFileDO existingFile = baseMapper.selectByFileMd5(fileMd5);
            if (existingFile != null) {
                log.info("文件已存在，返回已有文件信息: {}", existingFile.getFileName());
//                return convertToVO(existingFile);
                throw new IceeBootException("文件已存在");
            }

            // 获取OSS服务
            OSSService ossService = ossFactory.getService(dto.getProvider());

            // 构建OSS请求
            OSSRequest ossRequest = new OSSRequest()
                    .setAccessKeyId(ossKey.getAccessKeyId())
                    .setAccessKeySecret(ossKey.getAccessKeySecret())
                    .setBucketName(dto.getBucketName())
                    .setObjectKey(fileName)
                    .setContent(file.getBytes())
                    .setContentType(file.getContentType())
                    .setRegion(ossKey.getRegion())
                    .setEndpoint(ossKey.getEndpoint())
                    ;

            // 上传文件
            OSSResponse ossResponse = ossService.uploadFile(ossRequest).block();
            if (!Boolean.TRUE.equals(ossResponse.getSuccess())) {
                throw new RuntimeException("文件上传失败: " + ossResponse.getErrorMessage());
            }

            // 保存文件信息到数据库
            OssFileDO ossFile = new OssFileDO();
            ossFile.setFileName(fileName);
            ossFile.setOriginalName(originalFilename);
            ossFile.setFileSize(file.getSize());
            ossFile.setFileUrl(ossResponse.getFileUrl());
            ossFile.setFileType(file.getContentType());
            ossFile.setProvider(dto.getProvider());
            ossFile.setBucketName(dto.getBucketName());
            ossFile.setFileMd5(fileMd5);
            ossFile.setStatus(SystemConstants.Status.ACTIVE);

            this.save(ossFile);

            return convertToVO(ossFile);

        } catch (IOException e) {
            log.error("文件上传失败: {}", e.getMessage(), e);
            throw new RuntimeException("文件上传失败: " + e.getMessage());
        }
    }

    @Override
    public Resource downloadFile(Long id) {
        OssFileDO file = this.getById(id);
        if (file == null) {
            throw new IceeBootException("文件不存在");
        }

        // 获取桶信息
        OssBucketDO bucket = ossBucketService.getBucketByProviderAndName(file.getProvider(), file.getBucketName());
        if (bucket == null) {
            throw new IceeBootException("桶不存在");
        }

        // 获取密钥信息
        OssKeyVO ossKey = ossKeyService.getOssKeyById(bucket.getKeyId());
        if (ossKey == null) {
            throw new IceeBootException("密钥不存在");
        }

        // 获取OSS服务
        OSSService ossService = ossFactory.getService(file.getProvider());

        // 构建OSS请求
        OSSRequest ossRequest = new OSSRequest()
                .setAccessKeyId(ossKey.getAccessKeyId())
                .setAccessKeySecret(ossKey.getAccessKeySecret())
                .setBucketName(file.getBucketName())
                .setObjectKey(file.getFileName())
                .setRegion(ossKey.getRegion())
                .setEndpoint(ossKey.getEndpoint())
                .setOriginalFileName(file.getOriginalName())
                ;

        // 下载文件
        OSSResponse ossResponse = ossService.downloadFile(ossRequest).block();
        if (!Boolean.TRUE.equals(ossResponse.getSuccess())) {
            throw new RuntimeException("文件下载失败: " + ossResponse.getErrorMessage());
        }

        return new ByteArrayResource(ossResponse.getContent());
    }

    @Override
    public String generateDownloadUrl(Long id, Long expiration) {
        OssFileDO file = this.getById(id);
        if (file == null) {
            throw new IceeBootException("文件不存在");
        }

        // 获取桶信息
        OssBucketDO bucket = ossBucketService.getBucketByProviderAndName(file.getProvider(), file.getBucketName());
        if (bucket == null) {
            throw new IceeBootException("桶不存在");
        }

        // 获取密钥信息
        OssKeyVO ossKey = ossKeyService.getOssKeyById(bucket.getKeyId());
        if (ossKey == null) {
            throw new IceeBootException("密钥不存在");
        }

        // 获取OSS服务
        OSSService ossService = ossFactory.getService(file.getProvider());

        // 构建OSS请求
        OSSRequest ossRequest = new OSSRequest()
                .setAccessKeyId(ossKey.getAccessKeyId())
                .setAccessKeySecret(ossKey.getAccessKeySecret())
                .setBucketName(file.getBucketName())
                .setObjectKey(file.getFileName())
                .setRegion(ossKey.getRegion())
                .setEndpoint(ossKey.getEndpoint())
                .setOriginalFileName(file.getOriginalName())
                ;

        // 生成预签名下载URL
        OSSResponse ossResponse = ossService.generatePresignedUrl(ossRequest, expiration).block();
        if (!Boolean.TRUE.equals(ossResponse.getSuccess())) {
            throw new RuntimeException("生成下载链接失败: " + ossResponse.getErrorMessage());
        }

        return ossResponse.getFileUrl();
    }

    @Override
    public Boolean deleteFile(List<Long> ids) {
        if (ids == null || ids.isEmpty() || ids.stream().anyMatch(java.util.Objects::isNull)) return false;
        List<Long> failed = new ArrayList<>();
        for (Long id : new LinkedHashSet<>(ids)) {
            try {
                OssFileDO file = getById(id);
                if (file == null) continue; // 已删除的记录允许重试。
                if (!deleteObject(file) || (!removeById(id) && getById(id) != null)) {
                    failed.add(id);
                }
            } catch (RuntimeException error) {
                log.warn("删除 OSS 文件失败，保留记录供重试，id={}, errorType={}", id, error.getClass().getSimpleName());
                failed.add(id);
            }
        }
        if (!failed.isEmpty()) {
            throw new IceeBootException(ResponseMessage.File.DELETE_RETRY_IDS.formatted(failed));
        }
        return true;
    }

    private boolean deleteObject(OssFileDO file) {
        OssBucketDO bucket = ossBucketService.getBucketByProviderAndName(file.getProvider(), file.getBucketName());
        if (bucket == null) return false;
        OssKeyVO key = ossKeyService.getOssKeyById(bucket.getKeyId());
        if (key == null) return false;

        OSSRequest request = new OSSRequest()
                .setAccessKeyId(key.getAccessKeyId())
                .setAccessKeySecret(key.getAccessKeySecret())
                .setBucketName(file.getBucketName())
                .setObjectKey(file.getFileName())
                .setRegion(key.getRegion())
                .setEndpoint(key.getEndpoint());
        OSSResponse result = ossFactory.getService(file.getProvider()).deleteFile(request).block();
        return result != null && Boolean.TRUE.equals(result.getSuccess());
    }

    @Override
    public Long countFilesByBucketName(String bucketName) {
        return baseMapper.countByBucketName(bucketName);
    }

    @Override
    public OssFileDO getFileByNameAndBucket(String fileName, String bucketName) {
        return baseMapper.selectByFileNameAndBucketName(fileName, bucketName);
    }

    /**
     * 转换为VO对象
     */
    private OssFileVO convertToVO(OssFileDO file) {
        OssFileVO vo = new OssFileVO();
        BeanUtils.copyProperties(file, vo);

        // 格式化文件大小
        vo.setFileSizeFormatted(formatFileSize(file.getFileSize()));

        return vo;
    }

    /**
     * 生成文件名
     */
    private String generateFileName(String pathPrefix, String fileExtension) {
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        String uuid = UUID.randomUUID().toString().replace("-", "");

        StringBuilder fileName = new StringBuilder();
        if (StringUtils.hasText(pathPrefix)) {
            fileName.append(pathPrefix);
            if (!pathPrefix.endsWith("/")) {
                fileName.append("/");
            }
        }
        fileName.append(timestamp).append("/").append(uuid);
        if (StringUtils.hasText(fileExtension)) {
            fileName.append(".").append(fileExtension);
        }

        return fileName.toString();
    }

    /**
     * 获取文件扩展名
     */
    private String getFileExtension(String filename) {
        if (!StringUtils.hasText(filename)) {
            return "";
        }
        int lastDotIndex = filename.lastIndexOf(".");
        return lastDotIndex > 0 ? filename.substring(lastDotIndex + 1).toLowerCase() : "";
    }

    /**
     * 校验文件扩展名安全性
     */
    private void validateFileExtension(String extension, String originalFilename) {
        if (!StringUtils.hasText(extension)) {
            throw new IceeBootException("文件缺少扩展名，无法上传");
        }
        String ext = extension.toLowerCase();
        if (BLOCKED_EXTENSIONS.contains(ext)) {
            log.warn("拦截危险文件上传: {}", originalFilename);
            throw new IceeBootException("不允许上传此类型文件: ." + ext);
        }
        if (!ALLOWED_EXTENSIONS.contains(ext)) {
            log.warn("拦截未知类型文件上传: {}", originalFilename);
            throw new IceeBootException("不支持的文件类型: ." + ext);
        }
    }

    /**
     * 计算文件MD5
     */
    private String calculateMD5(byte[] fileBytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(fileBytes);
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("MD5算法不可用", e);
        }
    }

    /**
     * 格式化文件大小
     */
    private String formatFileSize(Long fileSize) {
        if (fileSize == null || fileSize == 0) {
            return "0 B";
        }

        String[] units = {"B", "KB", "MB", "GB", "TB"};
        int unitIndex = 0;
        double size = fileSize.doubleValue();

        while (size >= 1024 && unitIndex < units.length - 1) {
            size /= 1024;
            unitIndex++;
        }

        return String.format("%.2f %s", size, units[unitIndex]);
    }
}