UPDATE t_menu SET title='知识库',update_time=NOW() WHERE name='AgentKnowledge' AND title='知识库连接' AND del_flag=0;
UPDATE t_permission SET name='知识库',update_time=NOW() WHERE code='ai:knowledge' AND name='知识库连接' AND del_flag=0;
INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '查询文档列表','ai:knowledge:documents:api','api',p.id,'/v1/agent-console/knowledge/{id}/documents','GET','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:knowledge' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:knowledge:documents:api' AND del_flag=0);
INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '查看文档','ai:knowledge:document:api','api',p.id,'/v1/agent-console/knowledge/{id}/documents/{documentId}','GET','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:knowledge' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:knowledge:document:api' AND del_flag=0);
INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '导入文档','ai:knowledge:upload:api','api',p.id,'/v1/agent-console/knowledge/{id}/documents','POST','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:knowledge' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:knowledge:upload:api' AND del_flag=0);
INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '更新文档','ai:knowledge:edit:api','api',p.id,'/v1/agent-console/knowledge/{id}/documents','PUT','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:knowledge' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:knowledge:edit:api' AND del_flag=0);
INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '删除文档','ai:knowledge:remove:api','api',p.id,'/v1/agent-console/knowledge/{id}/documents/{documentId}','DELETE','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:knowledge' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:knowledge:remove:api' AND del_flag=0);
INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '检索文档','ai:knowledge:search:api','api',p.id,'/v1/agent-console/knowledge/{id}/search','POST','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:knowledge' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:knowledge:search:api' AND del_flag=0);
INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '检索会话原文和记忆','ai:session:recall:api','api',p.id,'/v1/agent-console/agents/{id}/sessions/{sessionId}/recall','POST','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:agent' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:session:recall:api' AND del_flag=0);
INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '查询人工待办','ai:run:interactions:api','api',p.id,'/v1/agents/{code}/runs/{runId}/interactions','GET','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:run' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:run:interactions:api' AND del_flag=0);
INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '答复人工待办','ai:run:reply:api','api',p.id,'/v1/agents/{code}/runs/{runId}/interactions/{id}/reply','POST','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:run' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:run:reply:api' AND del_flag=0);
INSERT INTO t_role_permission(role_id,permission_id,create_time,update_time,del_flag)
SELECT r.id,p.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_permission p
WHERE r.code='superAdmin' AND r.status='active' AND r.del_flag=0 AND p.code IN ('ai:knowledge:documents:api','ai:knowledge:document:api','ai:knowledge:upload:api','ai:knowledge:edit:api','ai:knowledge:remove:api','ai:knowledge:search:api','ai:session:recall:api','ai:run:interactions:api','ai:run:reply:api')
AND p.del_flag=0 AND p.status='active'
AND NOT EXISTS(SELECT 1 FROM t_role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id AND rp.del_flag=0);
