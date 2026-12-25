INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '查询本轮可选技能','ai:agent:skills:api','api',p.id,'/v1/agent-console/agents/{id}/available-skills','GET','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:agent' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:agent:skills:api' AND del_flag=0);
INSERT INTO t_role_permission(role_id,permission_id,create_time,update_time,del_flag)
SELECT r.id,p.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_permission p
WHERE r.code='superAdmin' AND r.status='active' AND r.del_flag=0 AND p.code='ai:agent:skills:api'
AND p.del_flag=0 AND p.status='active'
AND NOT EXISTS(SELECT 1 FROM t_role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id AND rp.del_flag=0);

INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '查看技能版本和引用','ai:skill:versions:api','api',p.id,'/v1/agent-console/skills/{id}/versions','GET','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:skill' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:skill:versions:api' AND del_flag=0);
INSERT INTO t_role_permission(role_id,permission_id,create_time,update_time,del_flag)
SELECT r.id,p.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_permission p
WHERE r.code='superAdmin' AND r.status='active' AND r.del_flag=0 AND p.code='ai:skill:versions:api'
AND p.del_flag=0 AND p.status='active'
AND NOT EXISTS(SELECT 1 FROM t_role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id AND rp.del_flag=0);

INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '比较技能版本','ai:skill:diff:api','api',p.id,'/v1/agent-console/skills/{id}/versions/diff','GET','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:skill' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:skill:diff:api' AND del_flag=0);
INSERT INTO t_role_permission(role_id,permission_id,create_time,update_time,del_flag)
SELECT r.id,p.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_permission p
WHERE r.code='superAdmin' AND r.status='active' AND r.del_flag=0 AND p.code='ai:skill:diff:api'
AND p.del_flag=0 AND p.status='active'
AND NOT EXISTS(SELECT 1 FROM t_role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id AND rp.del_flag=0);

INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '恢复技能版本','ai:skill:rollback:api','api',p.id,'/v1/agent-console/skills/{id}/versions/{version}/rollback','POST','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:skill' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:skill:rollback:api' AND del_flag=0);
INSERT INTO t_role_permission(role_id,permission_id,create_time,update_time,del_flag)
SELECT r.id,p.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_permission p
WHERE r.code='superAdmin' AND r.status='active' AND r.del_flag=0 AND p.code='ai:skill:rollback:api'
AND p.del_flag=0 AND p.status='active'
AND NOT EXISTS(SELECT 1 FROM t_role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id AND rp.del_flag=0);

INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '检查技能来源更新','ai:skill:github:check:api','api',p.id,'/v1/agent-console/skills/{id}/github/check','POST','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:skill' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:skill:github:check:api' AND del_flag=0);
INSERT INTO t_role_permission(role_id,permission_id,create_time,update_time,del_flag)
SELECT r.id,p.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_permission p
WHERE r.code='superAdmin' AND r.status='active' AND r.del_flag=0 AND p.code='ai:skill:github:check:api'
AND p.del_flag=0 AND p.status='active'
AND NOT EXISTS(SELECT 1 FROM t_role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id AND rp.del_flag=0);

INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '发布单项技能','ai:agent:publish:skill:api','api',p.id,'/v1/agent-console/agents/{id}/releases/skill','POST','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:agent' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:agent:publish:skill:api' AND del_flag=0);
INSERT INTO t_role_permission(role_id,permission_id,create_time,update_time,del_flag)
SELECT r.id,p.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_permission p
WHERE r.code='superAdmin' AND r.status='active' AND r.del_flag=0 AND p.code='ai:agent:publish:skill:api'
AND p.del_flag=0 AND p.status='active'
AND NOT EXISTS(SELECT 1 FROM t_role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id AND rp.del_flag=0);

INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '单独切换模型','ai:agent:publish:model:api','api',p.id,'/v1/agent-console/agents/{id}/releases/model','POST','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:agent' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:agent:publish:model:api' AND del_flag=0);
INSERT INTO t_role_permission(role_id,permission_id,create_time,update_time,del_flag)
SELECT r.id,p.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_permission p
WHERE r.code='superAdmin' AND r.status='active' AND r.del_flag=0 AND p.code='ai:agent:publish:model:api'
AND p.del_flag=0 AND p.status='active'
AND NOT EXISTS(SELECT 1 FROM t_role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id AND rp.del_flag=0);

INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '导入知识库文件','ai:knowledge:import:api','api',p.id,'/v1/agent-console/knowledge/{id}/import','POST','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:knowledge' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:knowledge:import:api' AND del_flag=0);
INSERT INTO t_role_permission(role_id,permission_id,create_time,update_time,del_flag)
SELECT r.id,p.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_permission p
WHERE r.code='superAdmin' AND r.status='active' AND r.del_flag=0 AND p.code='ai:knowledge:import:api'
AND p.del_flag=0 AND p.status='active'
AND NOT EXISTS(SELECT 1 FROM t_role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id AND rp.del_flag=0);

INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '查询智能体事件配置','ai:event:read:api','api',p.id,'/v1/agent-console/agents/{id}/events','GET','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:agent' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:event:read:api' AND del_flag=0);
INSERT INTO t_role_permission(role_id,permission_id,create_time,update_time,del_flag)
SELECT r.id,p.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_permission p
WHERE r.code='superAdmin' AND r.status='active' AND r.del_flag=0 AND p.code='ai:event:read:api'
AND p.del_flag=0 AND p.status='active'
AND NOT EXISTS(SELECT 1 FROM t_role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id AND rp.del_flag=0);

INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '保存智能体事件配置','ai:event:update:api','api',p.id,'/v1/agent-console/agents/{id}/events','PUT','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:agent' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:event:update:api' AND del_flag=0);
INSERT INTO t_role_permission(role_id,permission_id,create_time,update_time,del_flag)
SELECT r.id,p.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_permission p
WHERE r.code='superAdmin' AND r.status='active' AND r.del_flag=0 AND p.code='ai:event:update:api'
AND p.del_flag=0 AND p.status='active'
AND NOT EXISTS(SELECT 1 FROM t_role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id AND rp.del_flag=0);

INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '查询智能体通知记录','ai:event:deliveries:api','api',p.id,'/v1/agent-console/agents/{id}/events/deliveries','GET','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:agent' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:event:deliveries:api' AND del_flag=0);
INSERT INTO t_role_permission(role_id,permission_id,create_time,update_time,del_flag)
SELECT r.id,p.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_permission p
WHERE r.code='superAdmin' AND r.status='active' AND r.del_flag=0 AND p.code='ai:event:deliveries:api'
AND p.del_flag=0 AND p.status='active'
AND NOT EXISTS(SELECT 1 FROM t_role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id AND rp.del_flag=0);

INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '重投智能体通知','ai:event:retry:api','api',p.id,'/v1/agent-console/agents/{id}/events/deliveries/{deliveryId}/retry','POST','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:agent' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:event:retry:api' AND del_flag=0);
INSERT INTO t_role_permission(role_id,permission_id,create_time,update_time,del_flag)
SELECT r.id,p.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_permission p
WHERE r.code='superAdmin' AND r.status='active' AND r.del_flag=0 AND p.code='ai:event:retry:api'
AND p.del_flag=0 AND p.status='active'
AND NOT EXISTS(SELECT 1 FROM t_role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id AND rp.del_flag=0);

INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '下载知识库原件','ai:knowledge:source:api','api',p.id,'/v1/agent-console/knowledge/{id}/documents/{documentId}/source','GET','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:knowledge' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:knowledge:source:api' AND del_flag=0);
INSERT INTO t_role_permission(role_id,permission_id,create_time,update_time,del_flag)
SELECT r.id,p.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_permission p
WHERE r.code='superAdmin' AND r.status='active' AND r.del_flag=0 AND p.code='ai:knowledge:source:api'
AND p.del_flag=0 AND p.status='active'
AND NOT EXISTS(SELECT 1 FROM t_role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id AND rp.del_flag=0);
