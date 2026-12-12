"""Refresh-token sessions through the gateway on the -Test stack (auth-service JWT_ACCESS_TTL=PT1M, REFRESH_GRACE=PT10S)."""
import hashlib,http.client,importlib.util,json,re,secrets,time,uuid
from pathlib import Path
from urllib.parse import urlencode
root=Path(__file__).resolve().parent
spec=importlib.util.spec_from_file_location('h',root/'booking-security-smoke.py');h=importlib.util.module_from_spec(spec);spec.loader.exec_module(h)
ORIGIN='http://localhost:3000'
ACCESS_TTL=60
GRACE=10

def call(method,path,body=None,origin=ORIGIN,cookie=None,bearer=None,extra=None):
    headers={}
    if origin:headers['Origin']=origin
    if cookie:headers['Cookie']='rt='+cookie
    if bearer:headers['Authorization']='Bearer '+bearer
    data=None
    if body is not None:headers['Content-Type']='application/json';data=json.dumps(body)
    headers.update(extra or {})
    connection=http.client.HTTPConnection('localhost',8080,timeout=20)
    connection.request(method,path,data,headers)
    response=connection.getresponse();raw=response.read().decode()
    result=(response.status,response.getheaders(),raw);connection.close()
    return result

def json_body(raw):
    try:return json.loads(raw)
    except ValueError:return {}

def set_cookies(headers):
    return [value for name,value in headers if name.lower()=='set-cookie']

def refresh_cookie(headers):
    for value in set_cookies(headers):
        match=re.match(r'rt=([^;]*)',value)
        if match:return match.group(1),value
    return None,None

def main():
    for service in ['user-service','booking-service']:h.verify_running_clone(service)
    config=json.loads(h.run(h.COMPOSE+['config','--format','json']))['services']['auth-service']['environment']
    assert config['JWT_ACCESS_TTL']=='PT1M' and config['REFRESH_GRACE']=='PT10S','test overlay must set the short TTLs'
    prefix='refreshcheck_'+secrets.token_hex(6);password=secrets.token_urlsafe(24);accounts=[]
    def db(query):return h.sql('checkinn_user',query)
    def check(ok,name):
        print(json.dumps({'case':name,'result':'PASS' if ok else 'FAIL'}),flush=True)
        if not ok:raise AssertionError(name)
    def make_account(index):
        username=prefix+str(index);email=username+'@example.invalid'
        status,_,raw=call('POST','/api/auth/register',{'username':username,'email':email,'password':password,'fullName':'Synthetic refresh fixture'})
        check(status==200 and not json_body(raw).get('token'),'fixture registration');user=db("SELECT id FROM users WHERE username='"+username+"' AND email='"+email+"'")
        db("UPDATE users SET is_email_verified=true WHERE id='"+str(uuid.UUID(user))+"' AND username='"+username+"'")
        account={'email':email,'user':user};accounts.append(account);return account
    def login(account,pw=None):
        status,headers,raw=call('POST','/api/auth/login',{'usernameOrEmail':account['email'],'password':pw or password})
        body=json_body(raw);cookie,_=refresh_cookie(headers)
        return status,headers,body,cookie
    def bookings(account,access):return call('GET','/api/bookings/user/'+account['user'],bearer=access,origin=None)[0]
    try:
        account=make_account(0)
        status,headers,body,cookie=login(account);_,cookie_line=refresh_cookie(headers)
        check(status==200 and bool(cookie),'login sets the rt cookie')
        attributes=[part.strip().lower() for part in cookie_line.split(';')]
        check('httponly' in attributes and 'samesite=strict' in attributes and 'path=/api/auth' in attributes,'cookie is HttpOnly, SameSite=Strict, Path=/api/auth')
        check('secure' not in attributes,'Secure is off on the plain-http test stack (app.cookies.secure=false)')
        check(any(a.startswith('max-age=') and int(a.split('=')[1])>0 for a in attributes),'cookie has a positive Max-Age')
        check(body.get('expiresIn')==ACCESS_TTL and not any('refresh' in key.lower() for key in body) and cookie not in json.dumps(body),'body carries expiresIn=60 and never the refresh token')
        access=body['token'];check(bookings(account,access)==200,'fresh access token is accepted')

        preflight=call('OPTIONS','/api/auth/refresh',extra={'Access-Control-Request-Method':'POST','Access-Control-Request-Headers':'content-type,authorization'})
        names=[name.lower() for name,_ in preflight[1]]
        check(preflight[0]==200 and names.count('access-control-allow-origin')==1 and names.count('access-control-allow-credentials')==1,'preflight through the gateway has exactly one set of CORS headers')
        actual=call('POST','/api/auth/refresh',cookie=cookie)
        names=[name.lower() for name,_ in actual[1]]
        check(names.count('access-control-allow-origin')==1 and names.count('access-control-allow-credentials')==1 and dict((n.lower(),v) for n,v in actual[1])['access-control-allow-origin']==ORIGIN,'credentialed request through the gateway has exactly one set of CORS headers')
        check(actual[0]==200,'refresh with the cookie succeeds')
        second_access=json_body(actual[2])['token'];second_cookie,_=refresh_cookie(actual[1])
        check(bool(second_cookie) and second_cookie!=cookie and second_access!=access,'refresh rotates the cookie and issues a new access token')
        check(call('POST','/api/auth/refresh',cookie=cookie,origin='http://evil.example')[0]==403,'foreign Origin is rejected')
        check(call('POST','/api/auth/refresh',cookie=second_cookie,origin=None)[0]==403,'missing Origin is rejected')
        check(call('POST','/api/auth/refresh')[0]==401,'missing cookie is 401')

        replay=call('POST','/api/auth/refresh',cookie=cookie)
        check(replay[0]==200 and json_body(replay[2])['token']==second_access,'old cookie inside the grace window returns the same successor pair')
        newest=refresh_cookie(replay[1])[0]
        check(newest==second_cookie,'grace replay hands back the same successor cookie')

        time.sleep(ACCESS_TTL+5)
        check(bookings(account,second_access)==401,'access token is rejected after the 1 minute TTL')
        expired=call('POST','/api/auth/refresh',cookie=second_cookie)
        check(expired[0]==200,'refresh still works after the access token expired')
        third_access=json_body(expired[2])['token'];third_cookie,_=refresh_cookie(expired[1])
        check(bookings(account,third_access)==200,'refreshed access token is accepted')

        time.sleep(GRACE+2)
        reuse=call('POST','/api/auth/refresh',cookie=second_cookie)
        check(reuse[0]==401,'reuse after the grace window is rejected')
        check(call('POST','/api/auth/refresh',cookie=third_cookie)[0]==401,'reuse revoked the whole family')

        status,_,body,cookie=login(account);access=body['token']
        otp_status=call('POST','/api/auth/forgot-password?'+urlencode({'email':account['email']}))[0]
        otp=db("SELECT otp_code FROM otps WHERE email='"+account['email']+"'")
        check(otp_status==200 and bool(otp),'password reset challenge issued')
        status,_,raw=call('POST','/api/auth/reset-password',{'email':account['email'],'otpCode':otp,'newPassword':password+'x'})
        check(status==200 and json_body(raw).get('success') is True,'password reset completes')
        password_after=password+'x'
        check(call('POST','/api/auth/refresh',cookie=cookie)[0]==401,'refresh fails after a password reset')
        check(bookings(account,access)==401,'old access token fails after a password reset')

        status,_,body,cookie=login(account,password_after);access=body['token']
        check(status==200 and bookings(account,access)==200,'login with the new password works')
        out=call('POST','/api/auth/logout',cookie=cookie,bearer=access)
        check(out[0]==200 and any(re.match(r'rt=;|rt=\s*;',v) or 'max-age=0' in v.lower() for v in set_cookies(out[1])),'logout clears the cookie')
        check(bookings(account,access)==401,'access token is rejected after logout')
        check(call('POST','/api/auth/refresh',cookie=cookie)[0]==401,'refresh is rejected after logout')

        status,_,body,cookie=login(account,password_after)
        out=call('POST','/api/auth/logout',cookie=cookie)
        check(out[0]==200 and call('POST','/api/auth/refresh',cookie=cookie)[0]==401,'logout without an access token still ends the refresh family')
    finally:
        for item in accounts:
            db("DELETE FROM otps WHERE email='"+item['email']+"'")
        db("DELETE FROM user_profiles WHERE user_id IN (SELECT id FROM users WHERE username LIKE '"+prefix+"%'); DELETE FROM users WHERE username LIKE '"+prefix+"%'")
        check(db("SELECT count(*) FROM users WHERE username LIKE '"+prefix+"%'")=='0','synthetic accounts cleaned up')

if __name__=='__main__':main()
