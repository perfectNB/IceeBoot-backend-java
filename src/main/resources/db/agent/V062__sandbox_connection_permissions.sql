INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '查看沙箱连接','ai:sandbox:connection:list:api','api',p.id,'/v1/agent-console/sandbox-connections','GET','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:sandbox' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:sandbox:connection:list:api' AND del_flag=0);
INSERT INTO t_role_permission(role_id,permission_id,create_time,update_time,del_flag)
SELECT r.id,p.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_permission p
WHERE r.code='superAdmin' AND r.del_flag=0 AND p.code='ai:sandbox:connection:list:api' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id AND rp.del_flag=0);
INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '新增沙箱连接','ai:sandbox:connection:create:api','api',p.id,'/v1/agent-console/sandbox-connections','POST','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:sandbox' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:sandbox:connection:create:api' AND del_flag=0);
INSERT INTO t_role_permission(role_id,permission_id,create_time,update_time,del_flag)
SELECT r.id,p.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_permission p
WHERE r.code='superAdmin' AND r.del_flag=0 AND p.code='ai:sandbox:connection:create:api' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id AND rp.del_flag=0);
INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '更新沙箱连接','ai:sandbox:connection:update:api','api',p.id,'/v1/agent-console/sandbox-connections/{code}','PUT','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:sandbox' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:sandbox:connection:update:api' AND del_flag=0);
INSERT INTO t_role_permission(role_id,permission_id,create_time,update_time,del_flag)
SELECT r.id,p.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_permission p
WHERE r.code='superAdmin' AND r.del_flag=0 AND p.code='ai:sandbox:connection:update:api' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id AND rp.del_flag=0);
INSERT INTO t_permission(name,code,type,parent_id,path,method,status,sort,create_time,update_time,del_flag)
SELECT '测试沙箱连接','ai:sandbox:connection:test:api','api',p.id,'/v1/agent-console/sandbox-connections/{code}/test','POST','active',0,NOW(),NOW(),0 FROM t_permission p
WHERE p.code='ai:sandbox' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_permission WHERE code='ai:sandbox:connection:test:api' AND del_flag=0);
INSERT INTO t_role_permission(role_id,permission_id,create_time,update_time,del_flag)
SELECT r.id,p.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_permission p
WHERE r.code='superAdmin' AND r.del_flag=0 AND p.code='ai:sandbox:connection:test:api' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id AND rp.del_flag=0);
INSERT INTO t_menu(title,name,path,component,icon,parent_id,sort,type,hidden,keep_alive,requires_auth,status,permissions,create_time,update_time,del_flag)
SELECT '沙箱连接','SandboxConnections','/admin/agent-console/sandbox-connections','SandboxConnections','SetUp',p.id,7,'menu',0,0,1,'active','ai:sandbox:connection:list:api',NOW(),NOW(),0 FROM t_menu p
WHERE p.name='AgentConsoleRoot' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_menu m WHERE m.name='SandboxConnections' AND m.del_flag=0);
INSERT INTO t_role_menu(role_id,menu_id,create_time,update_time,del_flag)
SELECT r.id,m.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_menu m
WHERE r.code='superAdmin' AND r.del_flag=0 AND m.name='SandboxConnections' AND m.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_role_menu rm WHERE rm.role_id=r.id AND rm.menu_id=m.id AND rm.del_flag=0);
INSERT INTO t_menu(title,name,path,component,icon,parent_id,sort,type,hidden,keep_alive,requires_auth,status,permissions,create_time,update_time,del_flag)
SELECT '沙箱实例','SandboxInstanceList','/admin/agent-console/sandbox-instances','SandboxInstanceList','Monitor',p.id,7,'menu',0,0,1,'active','ai:sandbox:instances:api',NOW(),NOW(),0 FROM t_menu p
WHERE p.name='AgentConsoleRoot' AND p.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_menu m WHERE m.name='SandboxInstanceList' AND m.del_flag=0);
INSERT INTO t_role_menu(role_id,menu_id,create_time,update_time,del_flag)
SELECT r.id,m.id,NOW(),NOW(),0 FROM t_role r CROSS JOIN t_menu m
WHERE r.code='superAdmin' AND r.del_flag=0 AND m.name='SandboxInstanceList' AND m.del_flag=0 AND NOT EXISTS(SELECT 1 FROM t_role_menu rm WHERE rm.role_id=r.id AND rm.menu_id=m.id AND rm.del_flag=0);
