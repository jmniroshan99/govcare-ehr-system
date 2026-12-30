-- Applied only to the standalone Windows database, before the API accepts requests.
alter table app_users alter column password_hash drop default;
update app_users set password_hash=crypt(encode(gen_random_bytes(24),'hex'),gen_salt('bf',12)),
    status='suspended', credentials_version=credentials_version+1
where auth_uid in ('spring-superadmin','spring-demo-doctor','spring-demo-patient');
create table desktop_setup (singleton boolean primary key check (singleton), configured boolean not null);
insert into desktop_setup values(true,false);
