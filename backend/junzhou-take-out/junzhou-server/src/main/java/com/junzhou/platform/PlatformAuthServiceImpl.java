package com.junzhou.platform;

import com.junzhou.dto.EmployeeLoginDTO;
import com.junzhou.exception.LoginFailedException;
import com.junzhou.service.PasswordHashService;
import com.junzhou.vo.EmployeeLoginVO;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.util.*;

@Service("platformAuthService")
public class PlatformAuthServiceImpl implements PlatformAuthService {
 private final JdbcTemplate db;
 private final PasswordHashService passwords;
 private static final SecureRandom RANDOM=new SecureRandom();
 private static final long TTL=8*60*60*1000L;
 /** 初始化服务及其依赖。 */
 public PlatformAuthServiceImpl(javax.sql.DataSource source, PasswordHashService passwords) {this.db=new JdbcTemplate(source);this.passwords=passwords;}
 /**
  * 识别平台账号并校验密码，成功后签发平台会话。
  *
  * Null means the username belongs to the employee domain; credential errors never return null.
  */
 @Override
 @Transactional
 public EmployeeLoginVO loginIfPlatform(EmployeeLoginDTO input) {
  if(input==null || input.getUsername()==null || input.getPassword()==null)throw failure();
  List<Admin> rows=db.query("select id,username,password,name,status from platform_admin where lower(username)=lower(?) for update",(rs,n)->new Admin(rs.getLong("id"),rs.getString("username"),rs.getString("password"),rs.getString("name"),rs.getInt("status")), input.getUsername());
  if(rows.isEmpty()) {if(PlatformUsernames.reserved(input.getUsername()))throw failure();return null;}
  Admin admin=rows.get(0);
  if(admin.status!=1 || !passwords.matches(input.getPassword(),admin.password))throw failure();
  byte[] secret=new byte[32]; RANDOM.nextBytes(secret);
  String token="platform_"+Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
  db.update("insert into platform_session(id,admin_id,expires_at) values(?,?,?)",digest(token),admin.id,new Timestamp(System.currentTimeMillis()+TTL));
  return view(admin,token);
 }
 /** 校验平台会话令牌并返回管理员编号。 */
 @Override
 public Long authenticate(String token) {
  if(token==null || !token.matches("platform_[A-Za-z0-9_-]{43}"))return null;
  List<Long> ids=db.query("select a.id from platform_session s join platform_admin a on a.id=s.admin_id where s.id=? and s.expires_at>current_timestamp and a.status=1",(rs,n)->rs.getLong(1),digest(token));
  return ids.size()==1 ? ids.get(0):null;
 }
 /** 读取当前平台管理员的资料。 */
 @Override
 public EmployeeLoginVO me() {return view(current(false),null);}
 /** 注销指定的平台会话。 */
 @Override
 @Transactional public void logout(String token) {db.update("delete from platform_session where id=? and admin_id=?",digest(token),PlatformContext.requireAdminId());}
 /** 验证旧密码并更换平台管理员凭据。 */
 @Override
 @Transactional public void changePassword(PasswordChange input) {
  Admin admin=current(true);
  if(input==null || !passwords.matches(input.getOldPassword(),admin.password))throw new LoginFailedException("原密码不正确");
  String newPassword=input.getNewPassword();
  if(newPassword==null || newPassword.length()<8 || newPassword.length()>128)throw new LoginFailedException("新密码长度须为8至128位");
  db.update("update platform_admin set password=? where id=?",passwords.encode(newPassword),admin.id);
  db.update("delete from platform_session where admin_id=?",admin.id);
 }
 /** 读取当前已认证的平台管理员并按需加锁。 */
 private Admin current(boolean lock) {
  List<Admin> rows=db.query("select id,username,password,name,status from platform_admin where id=? and status=1"+(lock?" for update":""),(rs,n)->new Admin(rs.getLong("id"),rs.getString("username"),rs.getString("password"),rs.getString("name"),rs.getInt("status")),PlatformContext.requireAdminId());
  if(rows.isEmpty())throw new SecurityException("平台账号不可用");return rows.get(0);
 }
 /** 组装平台管理员登录或身份查询的返回数据。 */
 private EmployeeLoginVO view(Admin a,String token) {return EmployeeLoginVO.builder().id(a.id).userName(a.username).name(a.name).token(token).accountType("PLATFORM").build();}
 /** 构造不暴露账号是否存在的认证失败异常。 */
 private LoginFailedException failure(){return new LoginFailedException("账号或密码错误，或账号已停用");}
 /** 计算用于数据库比对的平台会话令牌摘要。 */
 static String digest(String token) {try {byte[] bytes=MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));StringBuilder out=new StringBuilder();for(byte b:bytes)out.append(String.format("%02x",b&255));return out.toString();}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
 private static class Admin {final Long id;final String username,password,name;final int status;
        /** 初始化平台管理员记录。 */
        Admin(Long id,String u,String p,String n,int s){this.id=id;username=u;password=p;name=n;status=s;}}
}
