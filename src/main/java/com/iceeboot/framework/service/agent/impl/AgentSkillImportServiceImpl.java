package com.iceeboot.framework.service.agent.impl;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.dto.create.agent.*;
import com.iceeboot.framework.service.agent.*;
import com.iceeboot.framework.mapper.agent.AgentSkillMapper;
import com.iceeboot.framework.model.agent.AgentSkillOrigin;
import com.iceeboot.framework.service.agent.support.*;
import com.iceeboot.framework.vo.agent.*;
import jakarta.validation.Validation;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
@RequiredArgsConstructor
public class AgentSkillImportServiceImpl implements IAgentSkillImportService {
    private final SkillArchiveParser parser;
    private final GithubSkillSource github;
    private final IAgentSkillService skills;
    private final AgentSkillMapper skillMapper;
    private final AgentJsonCodec codec;

    @Override
    public AgentSkillImportPreviewVO previewArchive(AgentSkillArchiveDTO request) {
        var file=request.getFile();
        if(file==null || file.isEmpty() || file.getSize()>SkillArchiveParser.MAX_ARCHIVE_BYTES)
            throw new IceeBootException(ResponseMessage.Agent.SKILL_IMPORT_LIMIT);
        try (var input=file.getInputStream()) {
            return parser.parse(SkillArchiveParser.readBounded(input,SkillArchiveParser.MAX_ARCHIVE_BYTES),
                    Objects.toString(file.getOriginalFilename(),"skill.zip"),null,false);
        } catch (IceeBootException e) { throw e; }
        catch (java.io.IOException e) { throw new IceeBootException(ResponseMessage.Agent.SKILL_IMPORT_ARCHIVE,e); }
    }
    @Override
    public AgentSkillImportPreviewVO previewGithub(AgentSkillGithubDTO request) {
        var archive=github.download(request);
        return parser.parse(archive.bytes(),"github.zip",archive.directory(),true);
    }
    /** 确认导入并在同一事务中记录首版来源，不再次请求远程仓库。 */
    @Override
    @Transactional(rollbackFor=Exception.class)
    public List<AgentSkillVO> commit(AgentSkillImportDTO request) {
        try (var factory=Validation.buildDefaultValidatorFactory()) {
            if(!factory.getValidator().validate(request).isEmpty())
                throw new IceeBootException(ResponseMessage.Agent.REQUEST_INVALID);
        }
        long total=0;
        Set<String> codes=new HashSet<>();
        for(var skill:request.getSkills()) {
            if(!codes.add(skill.getCode().toLowerCase(Locale.ROOT)))
                throw new IceeBootException(ResponseMessage.Agent.SKILL_IMPORT_DUPLICATE);
            total+=skill.getContent().length();
            if(skill.getResources()!=null) {
                for(var entry:skill.getResources().entrySet()) {
                    if(entry.getKey()==null || entry.getValue()==null)
                        throw new IceeBootException(ResponseMessage.Agent.REQUEST_INVALID);
                    total+=entry.getValue().length();
                }
            }
            if(total>SkillArchiveParser.MAX_EXPANDED_BYTES) throw new IceeBootException(ResponseMessage.Agent.SKILL_IMPORT_LIMIT);
        }
        List<AgentSkillVO> result=new ArrayList<>();
        AgentSkillGithubDTO source = request.getGithub();
        if (source != null) github.resolve(source);
        for (var skill : request.getSkills()) {
            var saved = skills.addResource(skill);
            if (source != null) {
                if (request.getSourcePaths() == null || !request.getSourcePaths().containsKey(skill.getCode())) {
                    throw new IceeBootException(ResponseMessage.Agent.SKILL_SOURCE_MISSING);
                }
                String location = request.getSourcePaths().get(skill.getCode());
                if (!".".equals(location)) SkillArchiveParser.safePath(location);
                var origin = new AgentSkillOrigin(source.getUrl().trim(), source.getRef(), source.getPath(), location);
                if (skillMapper.attachSource(saved.getId(), codec.json(origin)) != 1) {
                    throw new IceeBootException(ResponseMessage.Agent.RESOURCE_DETAIL_SAVE_FAILED);
                }
            }
            result.add(saved);
        }
        return result;
    }
}
