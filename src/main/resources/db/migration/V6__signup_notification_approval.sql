alter table member add column signup_approved_by varchar(255);

alter table notification add column signup_approved boolean not null default false;

update notification n
set signup_approved = true
from member m
where n.type = 'member.signup.requested'
  and n.resource_id = m.id
  and m.approval = 'APPROVED';

create index notification_type_resource_idx on notification (type, resource_id);
