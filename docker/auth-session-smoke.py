"""Real credentials/JWT/revocation contract on clones; no external OAuth or real email."""
import base64,hashlib,importlib.util,json,re,secrets,time,uuid
from pathlib import Path
root=Path(__file__).resolve().parent
spec=importlib.util.spec_from_file_location('h',root/'booking-security-smoke.py');h=importlib.util.module_from_spec(spec);spec.loader.exec_module(h)

def main():
    for service in ['user-service','booking-service']:h.verify_running_clone(service)
    config=json.loads(h.run(h.COMPOSE+['config','--format','json']))
    assert config['services']['notification-service']['environment']['SPRING_MAIL_HOST']=='mailpit'
    container=h.run(h.COMPOSE+['ps','-q','notification-service'])
    assert 'SPRING_MAIL_HOST=mailpit' in json.loads(h.run(['docker','inspect','--format','{{json .Config.Env}}',container]))
    suffix=uuid.uuid4().hex[:16];prefix='authcheck_'+suffix;password=secrets.token_urlsafe(24);tokens=[];generation_users=[]
    def api(service,method,path,body=None,token=None,gateway=False,headers=False):
        port='8081' if service=='auth-service' else '8084'
        base='http://api-gateway:8080' if gateway else 'http://localhost:'+port
        if gateway and service=='auth-service':path='/api/auth'+path
        command=h.COMPOSE+['exec','-T',service,'curl','-sS','--max-time','20','-X',method,'-w','\n%{http_code}']+(['-D','-'] if headers else [])
        if path.endswith('/logout'):command+=['-H','Origin: http://localhost:3000']
        data=None
        if body is not None:command+=['-H','Content-Type: application/json','--data-binary','@-'];data=json.dumps(body)
        if body is not None and token:command+=['-H','Authorization: Bearer '+token]
        elif token:command+=['-H','@-'];data='Authorization: Bearer '+token+'\n'
        raw=h.run(command+[base+path],data);head=''
        if headers:head,raw=re.split(r'\r?\n\r?\n',raw,maxsplit=1)
        text,_,code=raw.rpartition('\n')
        try:value=json.loads(text)
        except ValueError:value=None
        return (int(code),value,head) if headers else (int(code),value)
    def check(ok,name):
        print(json.dumps({'case':name,'result':'PASS' if ok else 'FAIL'}),flush=True)
        if not ok:raise AssertionError(name)
    def register(path,username,email):
        code,value,head=api('auth-service','POST',path,{'username':username,'email':email,'password':password,'fullName':'Synthetic auth fixture'},gateway=True,headers=True)
        if code!=200:return code,False,None
        silent=isinstance(value,dict) and not any(value.get(key) for key in ('token','accessToken','refreshToken')) and 'set-cookie' not in head.lower()
        return code,silent,str(uuid.UUID(h.sql('checkinn_user',"SELECT id FROM users WHERE username='"+username+"' AND email='"+email+"'")))
    def verify_session(email):
        otp=h.sql('checkinn_user',"SELECT otp_code FROM otps WHERE email='"+email+"'")
        code,value,head=api('auth-service','POST','/otp/verify',{'email':email,'otpCode':otp,'purpose':'REGISTER'},gateway=True,headers=True)
        return code,value,'set-cookie' in head.lower(),otp
    try:
        for index,role in enumerate(['CUSTOMER','OWNER','ADMIN']):
            username=prefix+str(index);email=username+'@example.invalid'
            path='/register-owner' if role=='OWNER' else '/register'
            code,silent,user=register(path,username,email)
            if code!=200:print(json.dumps({'diagnostic':'registration HTTP status','status':code}),flush=True)
            if code==200 and index==0:generation_users.append(user)
            check(code==200 and silent,'registration returns no tokens and no refresh cookie')
            check(api('auth-service','POST','/login',{'usernameOrEmail':email,'password':password})[0]==401,'unverified fixture cannot log in')
            generic='Tài khoản hoặc mật khẩu không đúng'
            code,value=api('auth-service','POST','/login',{'usernameOrEmail':email,'password':'synthetic-invalid-password'})
            check(code==401 and generic in json.dumps(value,ensure_ascii=False),'wrong password on an unverified account gives the generic error')
            code,value=api('auth-service','POST','/login',{'usernameOrEmail':email,'password':password})
            check(code==401 and generic not in json.dumps(value,ensure_ascii=False),'correct password on an unverified account gives the state-specific error')
            if index==0:
                code,value,cookie,otp=verify_session(email)
                check(code==200 and value.get('userId')==user and value.get('token') and value.get('emailVerified') is True and cookie,'REGISTER OTP verification returns the login-shaped session and refresh cookie')
                tokens.append(value['token'])
                code,again=api('auth-service','POST','/otp/verify',{'email':email,'otpCode':otp,'purpose':'REGISTER'},gateway=True)
                check(not (isinstance(again,dict) and again.get('token')),'REGISTER verify of an already-verified account returns no token')
            # Fixture preparation only: no claim of OTP delivery/verification or real admin provisioning.
            h.sql('checkinn_user',"UPDATE users SET is_email_verified=true,role='"+role+"' WHERE id='"+user+"' AND username='"+username+"'")
            for identifier,gateway in [(email,False),(username,True)]:
                code,value=api('auth-service','POST','/login',{'usernameOrEmail':identifier,'password':password,'role':'ADMIN'},gateway=gateway)
                check(code==200 and value['userId']==user and value['role']==role,'login uses canonical usernameOrEmail and persisted role')
                token=value['token'];tokens.append(token)
                claims=json.loads(base64.urlsafe_b64decode(token.split('.')[1]+'=='))
                check(claims['sub']==user and claims['role']==role,'issued internal JWT binds user and role')
            check(api('auth-service','POST','/login',{'usernameOrEmail':email,'password':'synthetic-invalid-password'})[0]==401,'wrong password never authenticates')
            check(api('booking-service','GET','/api/bookings/user/'+user,token=token,gateway=True)[0]==200,'real internal JWT authorizes own booking list')
            other=str(uuid.uuid4())
            if role!='ADMIN':check(api('booking-service','GET','/api/bookings/user/'+other,token=token,gateway=True)[0]==403,'real customer or owner JWT cannot list another user bookings')
            check(api('auth-service','POST','/logout',token=token,gateway=True)[0]==200,'logout revokes actual internal JWT')
            check(api('booking-service','GET','/api/bookings/user/'+user,token=token,gateway=True)[0]==401,'revoked internal JWT cannot be reused across services')
            if role=='CUSTOMER':
                code,value=api('auth-service','POST','/login',{'usernameOrEmail':email,'password':password})
                before=value['token'];tokens.append(before);replacement=secrets.token_urlsafe(24)
                check(api('booking-service','PUT','/api/user/change-password',{'currentPassword':password,'newPassword':replacement},token=before,gateway=True)[0]==200,'password change succeeds')
                check(api('booking-service','GET','/api/bookings/user/'+user,token=before,gateway=True)[0]==401,'token minted before the password change is rejected')
                check(api('auth-service','POST','/login',{'usernameOrEmail':email,'password':password})[0]==401,'old password no longer logs in')
                code,value=api('auth-service','POST','/login',{'usernameOrEmail':email,'password':replacement});tokens.append(value['token'] if code==200 else '')
                check(code==200 and api('booking-service','GET','/api/bookings/user/'+user,token=value['token'],gateway=True)[0]==200,'new password yields a working session')
                reset_email=prefix+'reset@example.invalid'
                code,_,reset_user=register('/register',prefix+'reset',reset_email)
                if reset_user:generation_users.append(reset_user)
                if reset_user:
                    h.sql('checkinn_user',"UPDATE users SET is_email_verified=false WHERE id='"+reset_user+"'")
                    h.run(h.COMPOSE+['exec','-T','redis','redis-cli','SET','auth:session-generation:'+reset_user,str(uuid.uuid4())])
                code,value,_,_=verify_session(reset_email)
                check(code==200 and reset_user and value.get('token') and api('booking-service','GET','/api/bookings/user/'+reset_user,token=value['token'],gateway=True)[0]==200,'REGISTER verify token after an earlier session reset is accepted by booking-service')
                tokens.append(value['token'])
        locked_email=prefix+'locked@example.invalid'
        code,_,locked_user=register('/register',prefix+'locked',locked_email)
        if locked_user:generation_users.append(locked_user)
        code,value,_,_=verify_session(locked_email)
        check(code==200 and value.get('token'),'fixture for the locked-account check obtains a session');old_token=value['token'];tokens.append(old_token)
        code,value=api('auth-service','POST','/login',{'usernameOrEmail':prefix+'2@example.invalid','password':password})
        check(code==200 and value.get('token'),'admin fixture logs in')
        tokens.append(value['token'])
        check(api('booking-service','GET','/api/bookings/user/'+locked_user,token=old_token,gateway=True)[0]==200,'session works before the account is locked')
        check(api('booking-service','POST','/api/user/admin/users/'+locked_user+'/lock',token=value['token'],gateway=True)[0]==200,'admin locks the account')
        check(api('booking-service','GET','/api/bookings/user/'+locked_user,token=old_token,gateway=True)[0]==401,'locked user old access token is rejected')
    finally:
        # Scope cleanup by generated username prefix; never delete copied accounts or shared queues.
        for user in filter(None,generation_users):
            h.run(h.COMPOSE+['exec','-T','redis','redis-cli','DEL','auth:session-generation:'+user])
        h.sql('checkinn_user',"DELETE FROM otps WHERE email LIKE '"+prefix+"%@example.invalid'; DELETE FROM user_profiles WHERE user_id IN (SELECT id FROM users WHERE username LIKE '"+prefix+"%'); DELETE FROM users WHERE username LIKE '"+prefix+"%'")
        for token in set(tokens):
            digest=hashlib.sha256(token.encode()).hexdigest()
            h.run(h.COMPOSE+['exec','-T','redis','redis-cli','DEL','auth:revoked-token:'+digest])
        check(h.sql('checkinn_user',"SELECT count(*) FROM users WHERE username LIKE '"+prefix+"%'")=='0','synthetic auth accounts cleaned up')

if __name__=='__main__':main()
