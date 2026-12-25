package com.iceeboot.framework.service.agent;

import com.iceeboot.framework.dto.create.agent.AgentKnowledgeDocumentDTO;
import com.iceeboot.framework.dto.create.agent.AgentKnowledgeSearchDTO;
import com.iceeboot.framework.dto.update.agent.AgentKnowledgeDocumentUpdateDTO;
import com.iceeboot.framework.model.agent.AgentFileContent;
import com.iceeboot.framework.model.agent.Capability;
import com.iceeboot.framework.model.agent.AgentKnowledgeSearch;
import com.iceeboot.framework.vo.agent.AgentKnowledgeDocumentVO;
import com.iceeboot.framework.vo.agent.AgentKnowledgeMatchVO;
import com.iceeboot.framework.vo.agent.AgentKnowledgeImportVO;
import java.util.List;

/** 管理端按库操作，运行端只能按已挂载的能力检索。
 * @author CodeIcee
 */
public interface IAgentKnowledgeDocumentService {
    /** 查询本地库的文档清单。 */
    List<AgentKnowledgeDocumentVO> list(long knowledgeId);

    /** 查看本库原文。 */
    AgentKnowledgeDocumentVO detail(long knowledgeId, long documentId);

    /** 导入文件并保存密文原件，重复正文返回已存在的文档编号。 */
    AgentKnowledgeImportVO importFile(long knowledgeId, String name, byte[] source);

    /** 只按所属库和文档 ID 读取当前版本原件。 */
    AgentFileContent download(long knowledgeId, long documentId);

    /** 导入文档并建立检索分片。 */
    AgentKnowledgeDocumentVO create(long knowledgeId, AgentKnowledgeDocumentDTO request);

    /** 替换文档和分片。 */
    AgentKnowledgeDocumentVO update(long knowledgeId, AgentKnowledgeDocumentUpdateDTO request);

    /** 删除文档及分片。 */
    void delete(long knowledgeId, long documentId);

    /** 管理端试查。 */
    List<AgentKnowledgeMatchVO> search(long knowledgeId, AgentKnowledgeSearchDTO request);

    /** 模型仅提供检索问题，不能指定或切换知识库。 */
    List<AgentKnowledgeMatchVO> searchBound(Capability library, String query);

    /** 统一检索时按发布快照限定每个库的文档及最低得分。 */
    List<AgentKnowledgeMatchVO> searchBound(Capability library, String query, AgentKnowledgeSearch options);
}
