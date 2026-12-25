INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '提交智能体任务','ai:run:submit:api','api',p.id,'/v1/agents/{code}/runs','POST','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:run' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:run:submit:api' AND del_flag=0);
INSERT INTO t_role_permission(role_id,permission_id,create_time,update_time,del_flag)
SELECT r.id,p.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_permission p
WHERE r.code='superAdmin' AND r.del_flag=0 AND p.code='ai:run:submit:api' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id AND rp.del_flag=0);

INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '查询智能体任务','ai:run:status:api','api',p.id,'/v1/agents/{code}/runs/{runId}','GET','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:run' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:run:status:api' AND del_flag=0);
INSERT INTO t_role_permission(role_id,permission_id,create_time,update_time,del_flag)
SELECT r.id,p.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_permission p
WHERE r.code='superAdmin' AND r.del_flag=0 AND p.code='ai:run:status:api' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id AND rp.del_flag=0);

INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '续接智能体输出','ai:run:events:api','api',p.id,'/v1/agents/{code}/runs/{runId}/events','GET','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:run' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:run:events:api' AND del_flag=0);
INSERT INTO t_role_permission(role_id,permission_id,create_time,update_time,del_flag)
SELECT r.id,p.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_permission p
WHERE r.code='superAdmin' AND r.del_flag=0 AND p.code='ai:run:events:api' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id AND rp.del_flag=0);

INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '停止智能体任务','ai:run:stop:api','api',p.id,'/v1/agents/{code}/runs/{runId}/cancel','POST','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:run' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:run:stop:api' AND del_flag=0);
INSERT INTO t_role_permission(role_id,permission_id,create_time,update_time,del_flag)
SELECT r.id,p.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_permission p
WHERE r.code='superAdmin' AND r.del_flag=0 AND p.code='ai:run:stop:api' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id AND rp.del_flag=0);
