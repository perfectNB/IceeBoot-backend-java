package com.iceeboot.framework.controller.agent;

import com.iceeboot.common.annotation.RequirePermission;
import com.iceeboot.common.core.domain.R;
import com.iceeboot.framework.dto.create.agent.AgentKnowledgeDocumentDTO;
import com.iceeboot.framework.dto.create.agent.AgentKnowledgeSearchDTO;
import com.iceeboot.framework.dto.update.agent.AgentKnowledgeDocumentUpdateDTO;
import com.iceeboot.framework.service.agent.IAgentKnowledgeDocumentService;
import com.iceeboot.framework.service.agent.security.AgentJobAccess;
import com.iceeboot.framework.vo.agent.AgentKnowledgeDocumentVO;
import com.iceeboot.framework.vo.agent.AgentKnowledgeMatchVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import com.iceeboot.framework.service.agent.runtime.KnowledgeImportReader;
import com.iceeboot.framework.vo.agent.AgentKnowledgeImportVO;
import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import java.nio.charset.StandardCharsets;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.util.List;

/** 本地知识库文档管理。
 * @author CodeIcee
 */
@Tag(name = "知识库文档管理")
@RestController
@RequestMapping("/v1/agent-console/knowledge/{id}")
@RequiredArgsConstructor
public class AgentKnowledgeDocumentController {
    private final IAgentKnowledgeDocumentService documents;
    private final AgentJobAccess access;

    /** 文档列表不包含正文。 */
    @Operation(summary = "查询文档列表")
    @GetMapping("/documents")
    @RequirePermission(dynamic = true)
    public R<List<AgentKnowledgeDocumentVO>> list(@PathVariable long id) {
        access.admin();
        return R.ok(documents.list(id));
    }

    /** 按库内编号读取文档。 */
    @Operation(summary = "查看文档")
    @GetMapping("/documents/{documentId}")
    @RequirePermission(dynamic = true)
    public R<AgentKnowledgeDocumentVO> detail(@PathVariable long id, @PathVariable long documentId) {
        access.admin();
        return R.ok(documents.detail(id, documentId));
    }

    /** 仅允许具有原件下载权限的超级管理员按库及文档编号读取原件。 */
    @Operation(summary = "下载知识库原件")
    @GetMapping("/documents/{documentId}/source")
    @RequirePermission(dynamic = true)
    public ResponseEntity<byte[]> download(@PathVariable long id, @PathVariable long documentId) {
        access.admin();
        var file = documents.download(id, documentId);
        var disposition = ContentDisposition.attachment().filename(file.name(), StandardCharsets.UTF_8).build();
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .body(file.content());
    }

    /** 按文件独立提交，重试时不重复写入已成功的正文。 */
    @Operation(summary = "导入知识库文件")
    @PostMapping("/import")
    @RequirePermission(dynamic = true)
    public R<AgentKnowledgeImportVO> importFile(@PathVariable long id, @RequestPart MultipartFile file) {
        access.admin();
        if (file.isEmpty() || file.getSize() > KnowledgeImportReader.MAX_BYTES) {
            throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_FILE_INVALID);
        }
        try {
            return R.ok(documents.importFile(id, file.getOriginalFilename(), file.getBytes()));
        } catch (IOException failure) {
            throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_FILE_INVALID);
        }
    }

    /** 同步导入文本及分片。 */
    @Operation(summary = "导入文档")
    @PostMapping("/documents")
    @RequirePermission(dynamic = true)
    public R<AgentKnowledgeDocumentVO> create(@PathVariable long id, @Valid @RequestBody AgentKnowledgeDocumentDTO request) {
        access.admin();
        return R.ok(documents.create(id, request));
    }

    /** 按原文档编号替换内容。 */
    @Operation(summary = "更新文档")
    @PutMapping("/documents")
    @RequirePermission(dynamic = true)
    public R<AgentKnowledgeDocumentVO> update(@PathVariable long id, @Valid @RequestBody AgentKnowledgeDocumentUpdateDTO request) {
        access.admin();
        return R.ok(documents.update(id, request));
    }

    /** 删除后禁止再次检索。 */
    @Operation(summary = "删除文档")
    @DeleteMapping("/documents/{documentId}")
    @RequirePermission(dynamic = true)
    public R<Void> delete(@PathVariable long id, @PathVariable long documentId) {
        access.admin();
        documents.delete(id, documentId);
        return R.ok();
    }

    /** 管理端试查复用与智能体相同的检索规则。 */
    @Operation(summary = "检索文档")
    @PostMapping("/search")
    @RequirePermission(dynamic = true)
    public R<List<AgentKnowledgeMatchVO>> search(@PathVariable long id, @Valid @RequestBody AgentKnowledgeSearchDTO request) {
        access.admin();
        return R.ok(documents.search(id, request));
    }
}
