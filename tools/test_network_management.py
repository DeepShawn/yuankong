"""Network changes stay asynchronous, authenticated, idempotent and secret-free."""
import hashlib
import ctypes
import io
import json
import os
from pathlib import Path
import sys
import tempfile
import threading
import time
import unittest
from unittest import mock
from types import SimpleNamespace
import uuid
import xml.etree.ElementTree as E

sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'windows'))
from native_wifi import NativeWifi, Guid, Interface, Available, Profile, ConnectionParameters, profile_xml
from network_management import HotspotKeepAlive, HotspotTimer, NETWORK_CHANGE_LOCK, NetworkAuthorization, NetworkManagement, WindowsNetwork, NetworkHardware, NETWORK_CLASSES, validate

class Error(Exception):pass
TEST_PASSWORD='test-only-network-password'
TEST_SALT=b'unit-test-salt-01'
TEST_VERIFIER=hashlib.pbkdf2_hmac('sha256',TEST_PASSWORD.encode(),TEST_SALT,NetworkAuthorization.ITERATIONS)
def authorization(**options):return NetworkAuthorization(salt=TEST_SALT,verifier=TEST_VERIFIER,admin=lambda:True,**options)

class FakeNetwork:
    def __init__(self):self.calls=[];self.release=threading.Event();self.entered=threading.Event();self.block=False;self.pair=False
    def read(self,area):return dict(supported=True,state='On',name='office',interfaces=[],devices=[],adapters=[])
    def perform(self,area,operation,params,challenge):
        self.calls.append((area,operation,dict(params)));self.entered.set()
        if self.block:self.release.wait(4)
        if self.pair:
            answer=challenge(dict(type='pairing',id='b'*32,kind='ProvidePin',display_code=''))
            if not answer['confirm']:raise ValueError('用户拒绝配对')
            raise ValueError('设备拒绝 PIN '+answer['pin'])
        if params.get('password'):raise ValueError('网卡拒绝密码 '+params['password'])
        return dict(confirmed=True,message='已确认')

class NetworkJobsTest(unittest.TestCase):
    def setUp(self):
        self.backend=FakeNetwork();self.manager=NetworkManagement(self.backend,grace=0,authorization=authorization())
        self.tokens={owner:self.manager.request(dict(action='unlock',password=TEST_PASSWORD),owner,Error)['network_token'] for owner in ('phone','other')}
    def call(self,owner='phone',**q):return self.manager.request(dict(q,network_token=self.tokens.get(owner)),owner,Error)
    def submit(self,**fields):return self.call(action='submit',area='hotspot',operation='start',confirm=True,**fields)
    def wait(self,ident):
        end=time.monotonic()+4
        while time.monotonic()<end:
            result=self.call(job=ident)
            if result['job'].get('finished'):return result
            time.sleep(.005)
        self.fail('Network worker did not finish')
    def test_slow_mutation_returns_job_without_holding_rpc_lock(self):
        self.backend.block=True
        result=self.submit();ident=result['job']['id'];self.assertTrue(self.backend.entered.wait(1))
        try:
            start=time.monotonic();self.assertTrue(self.call(job=ident)['busy']);self.assertLess(time.monotonic()-start,.15)
            with self.assertRaisesRegex(Error,'正在执行'):self.submit()
            self.assertTrue(self.manager.busy())
        finally:self.backend.release.set();self.wait(ident)
        self.assertFalse(self.manager.busy());self.assertEqual(1,len(self.backend.calls))
    def test_same_request_survives_disconnect_without_duplicate_submission(self):
        ident=uuid.uuid4().hex
        first=self.submit(request_id=ident);self.wait(first['job']['id'])
        second=self.submit(request_id=ident)
        self.assertEqual(first['job']['id'],second['job']['id']);self.assertEqual(1,len(self.backend.calls))
        self.assertEqual(first['job']['id'],self.call(request_id=ident)['job']['id'])
        with self.assertRaises(Error):self.call(action='submit',area='hotspot',operation='stop',confirm=True,request_id=ident)
    def test_owner_and_confirmation_are_required(self):
        with self.assertRaises(Error):self.submit(owner='')
        with self.assertRaises(Error):self.call(action='submit',area='hotspot',operation='start')
        first=self.submit();self.wait(first['job']['id'])
        with self.assertRaises(Error):self.call(owner='other',job=first['job']['id'])
        self.assertIsNone(self.call(owner='other',request_id=first['job']['request_id'])['job'])
    def test_passwords_are_removed_from_public_errors_results_and_worker_memory(self):
        secret='correct<&secret'
        result=self.call(action='submit',area='hotspot',operation='configure',params=dict(name='office',password=secret),confirm=True)
        final=self.wait(result['job']['id'])
        self.assertEqual('failed',final['job']['status']);self.assertNotIn(secret,json.dumps(final))
        self.assertEqual([],self.manager.jobs[result['job']['id']]['secrets'])
    def test_pairing_needs_explicit_phone_answer_and_never_leaks_entered_pin(self):
        self.backend.pair=True
        result=self.call(action='submit',area='bluetooth',operation='pair',params=dict(id='Bluetooth#test'),confirm=True)
        ident=result['job']['id'];end=time.monotonic()+2
        while self.call(job=ident)['job']['status']!='awaiting_input' and time.monotonic()<end:time.sleep(.005)
        question=self.call(job=ident)['job']['question'];self.assertEqual('ProvidePin',question['kind'])
        with self.assertRaises(Error):self.call(owner='other',action='answer',job=ident,question=question['id'],accept=True,pin='9876')
        with self.assertRaises(Error):self.call(action='answer',job=ident,question='wrong',accept=True,pin='9876')
        self.call(action='answer',job=ident,question=question['id'],accept=True,pin='9876')
        final=self.wait(ident);self.assertNotIn('9876',json.dumps(final));self.assertIn('[已隐藏]',final['job']['message'])
        self.assertIsNone(final['job']['question'])
    def test_declining_pairing_does_not_submit_a_pin(self):
        self.backend.pair=True
        result=self.call(action='submit',area='bluetooth',operation='pair',params=dict(id='device'),confirm=True)
        ident=result['job']['id'];end=time.monotonic()+2
        while not self.call(job=ident)['job'].get('question') and time.monotonic()<end:time.sleep(.005)
        self.call(action='answer',job=ident,question='b'*32,accept=False)
        self.assertIn('拒绝',self.wait(ident)['job']['message'])
    def test_separate_phones_never_receive_each_others_refresh_job(self):
        entered=threading.Event();release=threading.Event()
        original=self.backend.read
        def read(area):entered.set();release.wait(3);return original(area)
        self.backend.read=read
        first=self.call(action='refresh');self.assertTrue(entered.wait(1))
        try:
            second=self.call(owner='other',action='refresh')
            self.assertNotEqual(first['job']['id'],second['job']['id'])
        finally:release.set();self.wait(first['job']['id'])
    def test_finished_mutation_includes_fresh_state_and_failed_refresh_is_explicit(self):
        result=self.submit();final=self.wait(result['job']['id'])
        self.assertEqual('On',final['snapshot']['state'])
        self.backend.read=mock.Mock(side_effect=OSError('设备不可用'))
        result=self.call(action='refresh',area='bluetooth');final=self.wait(result['job']['id'])
        actual=self.call(area='bluetooth',job=result['job']['id'])
        self.assertFalse(actual['snapshot']['supported']);self.assertIn('设备不可用',final['job']['message'])

class NetworkAuthorizationTest(unittest.TestCase):
    def setUp(self):
        self.now=1000.;self.backend=FakeNetwork();self.auth=authorization(clock=lambda:self.now)
        self.manager=NetworkManagement(self.backend,grace=0,authorization=self.auth)
    def call(self,owner='phone',**q):return self.manager.request(q,owner,Error)
    def unlock(self,owner='phone'):return self.call(owner,action='unlock',password=TEST_PASSWORD)['network_token']
    def test_all_inventory_and_mutations_require_a_password_before_creating_jobs(self):
        self.assertTrue(self.call(action='auth_status')['admin'])
        for action in ('refresh','scan','status','submit','answer','timer_status'):
            with self.subTest(action=action),self.assertRaisesRegex(Error,'NETWORK_AUTH_REQUIRED'):
                self.call(action=action,operation='start',confirm=True)
        self.assertFalse(self.manager.jobs);self.assertFalse(self.backend.calls)
        with self.assertRaisesRegex(Error,'密码错误'):self.call(action='unlock',password='incorrect')
        token=self.unlock();self.assertEqual(64,len(token))
        self.assertNotIn(TEST_PASSWORD,str(self.auth.sessions));self.assertNotIn(token,str(self.manager.jobs))
        result=self.call(action='refresh',network_token=token)
        self.assertIn('job',result)
    def test_token_belongs_to_one_phone_expires_and_can_be_revoked(self):
        token=self.unlock()
        with self.assertRaisesRegex(Error,'NETWORK_AUTH_REQUIRED'):self.call(owner='other',network_token=token)
        self.call(owner='other',action='lock',network_token=token);self.call(network_token=token)
        self.now+=1800
        with self.assertRaisesRegex(Error,'NETWORK_AUTH_REQUIRED'):self.call(network_token=token)
        token=self.unlock();self.call(action='lock',network_token=token)
        with self.assertRaisesRegex(Error,'NETWORK_AUTH_REQUIRED'):self.call(network_token=token)
        with self.assertRaisesRegex(Error,'NETWORK_AUTH_REQUIRED'):self.call(network_token={'bad':'token'})
    def test_windows_administrator_is_required_at_login_and_every_request(self):
        self.auth.admin=lambda:False
        self.assertFalse(self.call(action='auth_status')['admin'])
        with self.assertRaisesRegex(Error,'NETWORK_ADMIN_REQUIRED'):self.unlock()
        self.auth.admin=lambda:True;token=self.unlock();self.auth.admin=lambda:False
        with self.assertRaisesRegex(Error,'NETWORK_ADMIN_REQUIRED'):self.call(action='refresh',network_token=token)
        self.assertFalse(self.backend.calls);self.assertFalse(self.manager.jobs)
    def test_repeated_failures_are_throttled_and_retry_does_not_save_password(self):
        for _ in range(5):
            with self.assertRaisesRegex(Error,'密码错误'):self.call(action='unlock',password='incorrect')
        with self.assertRaisesRegex(Error,'尝试过多'):self.unlock()
        self.now+=31;token=self.unlock();self.assertEqual(64,len(token))
        self.assertNotIn(TEST_PASSWORD,str(self.auth.__dict__))
    def test_unlock_removes_credentials_even_when_validation_fails(self):
        for password in ('incorrect','',None,{'bad':'value'}):
            q=dict(action='unlock',password=password)
            with self.assertRaisesRegex(Error,'密码错误'):self.manager.request(q,'phone',Error)
            self.assertNotIn('password',q)
        self.assertFalse(self.auth.sessions);self.assertFalse(self.manager.jobs)

    def test_global_throttle_cannot_be_bypassed_by_random_phone_ids(self):
        for index in range(30):
            with self.assertRaisesRegex(Error,'密码错误'):self.call(owner='phone-'+str(index),action='unlock',password='incorrect')
        with self.assertRaisesRegex(Error,'尝试过多'):self.unlock(owner='new-phone')
        self.assertFalse(self.auth.sessions);self.now+=61
        self.assertEqual(64,len(self.unlock(owner='new-phone')))

    def test_expiry_during_a_batch_does_not_cancel_or_repeat_the_windows_job(self):
        self.backend.block=True;token=self.unlock()
        query=dict(action='submit',operation='device_batch',area='bluetooth',params=dict(instances=['a','b'],enabled=False),confirm=True,request_id='c'*32)
        result=self.call(network_token=token,**query);ident=result['job']['id']
        self.assertTrue(self.backend.entered.wait(1));self.now+=1800
        with self.assertRaisesRegex(Error,'NETWORK_AUTH_REQUIRED'):self.call(job=ident,network_token=token)
        self.backend.release.set();token=self.unlock()
        deadline=time.monotonic()+3
        while not self.call(job=ident,network_token=token)['job'].get('finished') and time.monotonic()<deadline:time.sleep(.01)
        again=self.call(network_token=token,**query)
        self.assertEqual(ident,again['job']['id']);self.assertEqual(1,len(self.backend.calls))

class TimerBackend:
    def __init__(self):self.calls=[];self.state='On';self.stop_error=None;self.start_error=None;self.unconfirmed=False;self.started=threading.Event();self.after_stop=lambda:None
    def read(self,area):return dict(state=self.state,supported=True)
    def perform(self,area,operation,params,challenge):
        self.calls.append(operation)
        if operation=='stop':
            if self.stop_error:raise OSError(self.stop_error)
            self.after_stop()
            if not self.unconfirmed:self.state='Off'
        elif operation=='start':
            self.started.set()
            if self.start_error:raise OSError(self.start_error)
            if not self.unconfirmed:self.state='On'
        return dict(state=self.state)

    def recover_hotspot_if_off(self):
        self.calls.append('check')
        restarted=self.state=='Off'
        if restarted:self.perform('hotspot','start',{},None)
        return dict(state=self.state,restarted=restarted)

class HotspotTimerTest(unittest.TestCase):
    def setUp(self):
        self.now=100.;self.admin=True;self.backend=TimerBackend()
        self.timer=HotspotTimer(self.backend,lambda:self.admin,clock=lambda:self.now,wall=lambda:2000.,autostart=False)
    def test_seconds_are_bounded_integer_only_and_do_not_stop_a_hotspot_on_bad_input(self):
        for value in (0,-1,86401,True,1.5,'60',None):
            with self.subTest(value=value),self.assertRaises(ValueError):validate('hotspot','restart_after',dict(seconds=value))
            with self.assertRaises(ValueError):self.timer.schedule(value)
        self.assertFalse(self.backend.calls)
        self.assertEqual(dict(seconds=86400),validate('hotspot','restart_after',dict(seconds=86400)))
    def test_cancel_api_requires_the_current_exact_timer_identifier(self):
        for ident in ('',None,'not-a-timer','D'*32,32):
            with self.subTest(ident=ident),self.assertRaises(ValueError):validate('hotspot','cancel_restart',dict(timer_id=ident))
        self.assertEqual(dict(timer_id='d'*32),validate('hotspot','cancel_restart',dict(timer_id='d'*32)))

    def test_countdown_starts_only_after_off_confirmation_and_fires_exactly_once(self):
        self.backend.after_stop=lambda:setattr(self,'now',105.)
        self.timer.schedule(10);first=self.timer.status()
        self.assertEqual(10,first['remaining_seconds']);self.assertEqual(2010,first['due_at'])
        self.now=114.1;self.assertEqual(1,self.timer.status()['remaining_seconds']);self.assertFalse(self.timer.run_due())
        self.now=115.;self.assertTrue(self.timer.run_due());self.assertEqual('completed',self.timer.status()['status'])
        self.assertFalse(self.timer.run_due());self.assertEqual(['stop','start'],self.backend.calls)
    def test_cancel_retains_off_state_and_stale_identifiers_cannot_cancel_a_new_schedule(self):
        self.timer.schedule(10);ident=self.timer.status()['id']
        self.timer.cancel(ident);self.now+=20;self.assertFalse(self.timer.run_due())
        self.assertEqual('Off',self.backend.state);self.assertEqual(['stop'],self.backend.calls)
        self.timer.schedule(10)
        with self.assertRaisesRegex(ValueError,'已变化'):self.timer.cancel(ident)
        with self.assertRaisesRegex(ValueError,'已有'):self.timer.schedule(20)
        self.assertEqual('waiting',self.timer.status()['status']);self.timer.cancel()
    def test_unconfirmed_or_failed_stop_never_arms_an_automatic_start(self):
        for failure in (False,True):
            self.backend.unconfirmed=not failure;self.backend.stop_error='driver refused' if failure else None
            with self.assertRaises((OSError,ValueError)):self.timer.schedule(5)
            self.now+=10;self.assertFalse(self.timer.run_due());self.assertEqual('failed',self.timer.status()['status'])
        self.assertNotIn('start',self.backend.calls)
    def test_start_failure_or_missing_confirmation_is_reported_without_automatic_retry(self):
        for failure in (False,True):
            self.backend.unconfirmed=False;self.timer.schedule(5);self.now+=5
            self.backend.unconfirmed=not failure;self.backend.start_error='driver refused' if failure else None
            self.timer.run_due();self.assertEqual('failed',self.timer.status()['status'])
            self.assertFalse(self.timer.run_due())
        self.assertEqual(2,self.backend.calls.count('start'))
    def test_due_operation_checks_administrator_and_waits_for_other_network_changes(self):
        self.timer.schedule(1);self.now+=1
        entered=threading.Event();release=threading.Event()
        def hold():
            with NETWORK_CHANGE_LOCK:entered.set();release.wait(3)
        thread=threading.Thread(target=hold);thread.start();self.assertTrue(entered.wait(1))
        try:
            self.assertFalse(self.timer.run_due());self.assertEqual('waiting',self.timer.status()['status'])
            self.timer.cancel(self.timer.status()['id'])
        finally:release.set();thread.join(2)
        self.assertFalse(self.timer.run_due());self.assertEqual(['stop'],self.backend.calls)
        self.timer.schedule(1);self.now+=1;self.admin=False;self.timer.run_due()
        self.assertEqual('failed',self.timer.status()['status']);self.assertNotIn('start',self.backend.calls)
    def test_background_worker_runs_without_a_phone_or_status_polling(self):
        timer=HotspotTimer(self.backend,lambda:True);timer.schedule(1)
        self.assertTrue(self.backend.started.wait(3),'Windows worker must run without any phone request')
        deadline=time.monotonic()+1
        while timer.active() and time.monotonic()<deadline:time.sleep(.01)
        self.assertEqual('completed',timer.status()['status']);self.assertEqual(['stop','start'],self.backend.calls)

class NetworkTimerJobsTest(unittest.TestCase):
    call=NetworkJobsTest.call
    wait=NetworkJobsTest.wait
    def setUp(self):
        self.now=100.;self.backend=TimerBackend();auth=authorization()
        timer=HotspotTimer(self.backend,auth.admin,clock=lambda:self.now,autostart=False)
        root=tempfile.TemporaryDirectory();self.addCleanup(root.cleanup)
        self.manager=NetworkManagement(self.backend,grace=0,authorization=auth,timer=timer,
            keepalive_path=Path(root.name)/'hotspot-keepalive.json')
        self.tokens={'phone':self.manager.request(dict(action='unlock',password=TEST_PASSWORD),'phone',Error)['network_token']}
    def schedule(self):return self.call(action='submit',area='hotspot',operation='restart_after',confirm=True,params=dict(seconds=10),request_id='d'*32)
    def test_reconnect_duplicate_and_expired_login_do_not_repeat_or_cancel_a_confirmed_timer(self):
        first=self.schedule();self.wait(first['job']['id']);self.assertEqual(first['job']['id'],self.schedule()['job']['id'])
        self.assertEqual(['stop'],self.backend.calls);self.assertTrue(self.manager.busy())
        token=self.tokens['phone'];self.manager.authorization.revoke('phone',token)
        with self.assertRaisesRegex(Error,'NETWORK_AUTH_REQUIRED'):self.call(action='timer_status')
        self.now+=10;self.manager.timer.run_due();self.assertEqual(['stop','start'],self.backend.calls)
        self.tokens['phone']=self.manager.request(dict(action='unlock',password=TEST_PASSWORD),'phone',Error)['network_token']
        self.assertEqual('completed',self.call(action='timer_status')['timer']['status']);self.assertFalse(self.manager.busy())
    def test_manual_hotspot_stop_cancels_pending_reopen_and_status_reads_are_nonblocking(self):
        first=self.schedule();self.wait(first['job']['id']);self.assertEqual('waiting',self.call(action='timer_status')['timer']['status'])
        next_job=self.call(action='submit',area='hotspot',operation='stop',confirm=True)
        self.wait(next_job['job']['id']);self.now+=30;self.manager.timer.run_due()
        self.assertNotIn('start',self.backend.calls);self.assertEqual('cancelled',self.call(action='timer_status')['timer']['status'])

    def test_keepalive_preference_is_an_authenticated_confirmed_operation(self):
        request=dict(action='submit',area='hotspot',operation='set_keepalive',params=dict(enabled=True))
        with self.assertRaisesRegex(Error,'NETWORK_AUTH_REQUIRED'):
            self.call(owner='other',confirm=True,**request)
        with self.assertRaisesRegex(Error,'请先在手机确认'):
            self.call(**request)
        self.assertFalse(self.call(action='timer_status')['keepalive']['enabled'])
        ident=self.call(confirm=True,**request)['job']['id']
        self.assertTrue(self.wait(ident)['keepalive']['enabled'])
        self.assertFalse(self.backend.calls)
        first=self.schedule();self.wait(first['job']['id'])
        keepalive=self.manager.keepalive
        deadline=keepalive.deadline
        keepalive.clock=lambda:deadline
        keepalive.run_due()
        self.assertEqual(['stop'],self.backend.calls)
        self.assertIn('定时任务',self.call(action='timer_status')['keepalive']['message'])
        self.now+=10;self.manager.timer.run_due()
        self.assertEqual(['stop','start'],self.backend.calls)


class HotspotKeepAliveTest(unittest.TestCase):
    def setUp(self):
        root=tempfile.TemporaryDirectory();self.addCleanup(root.cleanup)
        self.path=Path(root.name)/'hotspot-keepalive.json'
        self.backend=TimerBackend()
        self.admin=True
        self.now=0
        self.keepalive=self.new_keepalive()

    def new_keepalive(self):
        return HotspotKeepAlive(self.path,self.backend,lambda:self.admin,lambda:False,clock=lambda:self.now)

    def test_checks_on_interval_and_only_recovers_off_hotspot(self):
        self.keepalive.run_due()
        self.assertFalse(self.backend.calls)
        self.keepalive.set_enabled(True)
        self.now=599;self.keepalive.run_due()
        self.assertEqual(1,self.keepalive.status()['remaining_seconds'])
        self.assertFalse(self.backend.calls)
        self.now=600;self.keepalive.run_due()
        self.backend.state='InTransition'
        self.now=1200;self.keepalive.run_due()
        self.backend.state='Off'
        self.now=1800;self.keepalive.run_due();self.keepalive.run_due()
        self.assertEqual(['check','check','check','start'],self.backend.calls)
        self.assertEqual('On',self.backend.state)
        self.assertEqual(600,self.keepalive.status()['remaining_seconds'])

    def test_saved_preference_reloads_and_disable_stops_future_checks(self):
        self.keepalive.set_enabled(True)
        restarted=self.new_keepalive()
        self.assertTrue(restarted.status()['enabled'])
        restarted.set_enabled(False)
        self.now=1200;restarted.run_due()
        self.assertFalse(self.backend.calls)
        self.assertFalse(self.new_keepalive().status()['enabled'])

    def test_failed_start_retries_at_the_next_interval_and_requires_admin(self):
        self.keepalive.set_enabled(True)
        self.admin=False;self.backend.state='Off'
        self.now=600;self.keepalive.run_due()
        self.assertFalse(self.backend.calls)
        self.assertIn('管理员',self.keepalive.status()['message'])
        self.admin=True;self.backend.start_error='设备暂不可用'
        self.now=1200;self.keepalive.run_due();self.keepalive.run_due()
        self.assertEqual(['check','start'],self.backend.calls)
        self.assertIn('设备暂不可用',self.keepalive.status()['message'])
        self.backend.start_error=None
        self.now=1800;self.keepalive.run_due()
        self.assertEqual('On',self.backend.state)

    def test_worker_starts_without_an_android_connection_or_poll(self):
        worker=HotspotKeepAlive(self.path,self.backend,lambda:True,lambda:False)
        self.backend.state='Off'
        with mock.patch.object(worker,'INTERVAL',.03):
            thread=threading.Thread(target=worker.watch,daemon=True)
            thread.start()
            try:
                worker.set_enabled(True)
                self.assertTrue(self.backend.started.wait(2))
            finally:
                worker.close()
                thread.join(2)
        self.assertFalse(thread.is_alive())
        self.assertEqual('On',self.backend.state)


class NetworkValidationTest(unittest.TestCase):
    def test_keepalive_accepts_only_explicit_booleans_and_recovery_is_internal(self):
        for value in (0,1,'true',None):
            with self.subTest(value=value),self.assertRaises(ValueError):
                validate('hotspot','set_keepalive',dict(enabled=value))
        with self.assertRaises(ValueError):validate('hotspot','recover_if_off',{})
        self.assertEqual(dict(enabled=False),validate('hotspot','set_keepalive',dict(enabled=False)))

    def test_device_changes_require_exact_instance_boolean_and_current_area(self):
        with self.assertRaises(ValueError):validate('bluetooth','device',dict(instance='device',enabled=1))
        backend=WindowsNetwork();backend.hw=mock.Mock()
        backend.hardware=mock.Mock(return_value=[dict(id='net-1',kind='net',enabled=True,problem=0)])
        with mock.patch('network_management.ctypes_admin',return_value=True):
            with self.assertRaisesRegex(ValueError,'当前分类'):backend.perform('bluetooth','device',dict(instance='net-1',enabled=False),None)
            backend.hw.set_enabled.assert_not_called()
            backend.hw.status.return_value=dict(enabled=False,problem=22)
            result=backend.perform('wifi','device',dict(instance='net-1',enabled=False),None)
        self.assertTrue(result['confirmed']);backend.hw.set_enabled.assert_called_once_with('net-1',False)
    def test_device_changes_never_auto_elevate_or_target_usb_parent_classes(self):
        backend=WindowsNetwork();backend.hw=mock.Mock()
        backend.hardware=mock.Mock(return_value=[dict(id='bt-1',kind='bluetooth',enabled=True,problem=0)])
        with mock.patch('network_management.ctypes_admin',return_value=False),self.assertRaisesRegex(ValueError,'管理员'):
            backend.perform('bluetooth','device',dict(instance='bt-1',enabled=False),None)
        backend.hw.set_enabled.assert_not_called()
        device=NetworkHardware.__new__(NetworkHardware)
        with mock.patch('network_management.change_state',return_value={}) as change:
            device.set_enabled('bt-1',False)
        self.assertEqual(NETWORK_CLASSES,change.call_args.args[2]);self.assertEqual(2,len(NETWORK_CLASSES))
    def test_batch_validation_is_bounded_typed_and_rejects_duplicates(self):
        for values in ([],['a']*2,list(map(str,range(33)))):
            with self.assertRaises(ValueError):validate('bluetooth','device_batch',dict(instances=values,enabled=False))
        with self.assertRaises(ValueError):validate('wifi','device_batch',dict(instances=['a'],enabled=1))
        with self.assertRaises(ValueError):validate('wifi','adapter_batch',dict(adapters=[str(uuid.uuid4())],enabled=True))
        self.assertEqual(['a','b'],validate('bluetooth','device_batch',dict(instances=['a','b'],enabled=False))['instances'])
        self.assertEqual(['02:21:32:43:54:65'],validate('hotspot','client_access_batch',dict(addresses=['022132435465'],blocked=True))['addresses'])
    def test_device_batch_reads_once_continues_after_failure_and_keeps_exact_results(self):
        backend=WindowsNetwork();backend.hw=mock.Mock()
        backend.hardware=mock.Mock(return_value=[dict(id='bt-a',kind='bluetooth',name='A',enabled=True,problem=0),
            dict(id='bt-b',kind='bluetooth',name='B',enabled=True,problem=0),dict(id='net-x',kind='net',enabled=True,problem=0)])
        backend.hw.set_enabled.side_effect=[OSError('driver rejected A'),{}]
        backend.hw.status.return_value=dict(enabled=False,problem=22)
        with mock.patch('network_management.ctypes_admin',return_value=True):
            result=backend.perform('bluetooth','device_batch',dict(instances=['bt-a','bt-b','net-x','missing'],enabled=False),None)
        self.assertFalse(result['confirmed']);self.assertEqual([False,True,False,False],[r['confirmed'] for r in result['items']])
        self.assertEqual(['bt-a','bt-b'],[c.args[0] for c in backend.hw.set_enabled.call_args_list]);backend.hardware.assert_called_once()
    def test_adapter_batch_confirms_real_state_and_continues_after_a_driver_failure(self):
        backend=WindowsNetwork();a,b,c=[str(uuid.uuid4()) for _ in range(3)]
        items=[dict(id=x,name=x,status='Up') for x in (a,b,c)]
        def run(q):
            if q['operation']=='status':return dict(adapters=items)
            if q['adapter']==a:raise OSError('refused')
            if q['adapter']==b:items[1]['status']='Disabled'
            return {}
        backend.run=mock.Mock(side_effect=run)
        with mock.patch('network_management.ctypes_admin',return_value=True):
            result=backend.perform('adapters','adapter_batch',dict(adapters=[a,b,c],enabled=False),None)
        self.assertEqual([False,True,False],[r['confirmed'] for r in result['items']]);self.assertFalse(result['confirmed'])

    def test_profile_xml_escapes_credentials_and_uses_exact_ssid_bytes(self):
        ssid='办公<&WiFi'.encode().hex();secret='test<&password'
        xml=profile_xml(ssid,'办公<&WiFi',7,secret)
        root=E.fromstring(xml);ns={'w':'http://www.microsoft.com/networking/WLAN/profile/v1'}
        self.assertEqual(ssid.upper(),root.find('.//w:hex',ns).text)
        self.assertEqual(secret,root.find('.//w:keyMaterial',ns).text)
        self.assertEqual('manual',root.find('w:connectionMode',ns).text)
        self.assertNotIn('<&password',xml)
    def test_unsafe_or_unsupported_settings_are_rejected_before_system_calls(self):
        invalid=[('hotspot','configure',dict(name='a',password='short')),('hotspot','configure',dict(name='中'*12,password='12345678')),
                 ('wifi','connect',dict(interface='not-guid')),('adapters','dns',dict(adapter=str(uuid.uuid4()),servers=['hostname'])),
                 ('bluetooth','radio',dict(name='Bluetooth',enabled=1))]
        for area,op,params in invalid:
            with self.subTest(area=area,op=op),self.assertRaises(ValueError):validate(area,op,params)
        with self.assertRaisesRegex(ValueError,'企业'):profile_xml('616263','abc',6,'12345678')
    def test_open_wifi_never_adds_a_shared_key(self):
        self.assertNotIn('sharedKey',profile_xml('616263','abc',1))
    def test_dns_allows_ipv4_and_ipv6_and_empty_restores_automatic(self):
        adapter=str(uuid.uuid4())
        self.assertEqual(['1.1.1.1','2606:4700:4700::1111'],validate('adapters','dns',dict(adapter=adapter,servers=['1.1.1.1','2606:4700:4700::1111']))['servers'])
        self.assertEqual([],validate('adapters','dns',dict(adapter=adapter,servers=[]))['servers'])

class NetworkTransportTest(unittest.TestCase):
    def process(self,lines):
        class Input(io.StringIO):
            def close(self):self.sent=self.getvalue();super().close()
        return SimpleNamespace(stdin=Input(),stdout=io.StringIO(lines),stderr=io.StringIO(),wait=mock.Mock(return_value=0))
    def test_helper_receives_password_only_on_stdin_and_reports_native_failure(self):
        process=self.process('123\n'+json.dumps(dict(ok=False,error='Access denied'))+'\n')
        request=dict(area='hotspot',operation='configure',name='office',password='unique-network-secret')
        with mock.patch('network_management.subprocess.Popen',return_value=process) as popen:
            with self.assertRaisesRegex(OSError,'Access denied'):WindowsNetwork().run(request)
        self.assertEqual(request,json.loads(process.stdin.sent))
        self.assertNotIn(request['password'],' '.join(popen.call_args.args[0]))
        self.assertEqual(0x08000000,popen.call_args.kwargs['creationflags'])
        self.assertTrue(process.stdout.closed);self.assertTrue(process.stderr.closed)
    def test_unhandled_pairing_challenge_is_declined_never_silently_accepted(self):
        event=dict(type='pairing',id='b'*32,kind='ConfirmOnly')
        process=self.process(json.dumps(event)+'\n'+json.dumps(dict(ok=True,data={}))+'\n')
        with mock.patch('network_management.subprocess.Popen',return_value=process):
            WindowsNetwork().run(dict(area='bluetooth',operation='pair',id='device'))
        response=json.loads(process.stdin.sent.splitlines()[1])
        self.assertEqual(dict(confirm=False,id='b'*32),response)

@unittest.skipUnless(os.name=='nt','Requires real Windows WLAN and WinRT metadata')
class NativeNetworkTest(unittest.TestCase):
    def test_hotspot_helper_recovers_only_an_off_hotspot(self):
        script_path=Path(__file__).resolve().parents[1]/'windows/network_winrt.ps1'
        script=script_path.read_text(encoding='utf-8')
        entry="\ntry {\n    if($request.area -eq 'hotspot_inventory') {"
        self.assertEqual(1,script.count(entry))
        stand_ins="""
function Load-Runtime {}
function Hotspot-Manager {
    return [pscustomobject]@{TetheringOperationalState=$request.test_state}
}
function Set-Hotspot($manager,[bool]$on) {
    if(!$on -or $manager.TetheringOperationalState -ne 'Off'){throw 'Unexpected hotspot change'}
    $manager.TetheringOperationalState='On'
}
"""
        script=script.replace(entry,stand_ins+entry,1)
        with mock.patch.object(Path,'read_text',return_value=script):
            for state in ('Off','On','InTransition','Unknown'):
                with self.subTest(state=state):
                    result=WindowsNetwork().run(dict(area='hotspot',operation='recover_if_off',test_state=state))
                    self.assertEqual(dict(state='On' if state=='Off' else state,restarted=state=='Off'),result)

    def test_native_network_and_bluetooth_inventory_is_read_only_and_has_real_problem_codes(self):
        items=WindowsNetwork().hardware()
        self.assertIsInstance(items,list)
        for item in items:
            self.assertIn(item['kind'],('net','bluetooth'));self.assertIsInstance(item['id'],str)
            self.assertIsInstance(item['problem'],int)
    def test_native_wlan_structures_match_windows_abi_and_service_errors_are_explicit(self):
        self.assertEqual([16,532,628,516,40],[ctypes.sizeof(t) for t in (Guid,Interface,Available,Profile,ConnectionParameters)])
        try:result=NativeWifi().status()
        except OSError as exc:self.assertIn('Windows',str(exc))
        else:self.assertIsInstance(result['interfaces'],list)
    def test_winrt_pairing_and_discovery_callbacks_bind_without_runspace(self):
        result=WindowsNetwork().run(dict(area='selftest',operation='status'))
        self.assertTrue(result['pairing_bridge']);self.assertTrue(result['discovery_bridge'])
    def test_native_adapter_snapshot_has_stable_ids_and_no_passwords(self):
        result=WindowsNetwork().read('adapters')
        self.assertTrue(result['supported']);self.assertNotIn('password',json.dumps(result).lower())
        for item in result['adapters']:uuid.UUID(item['id'])
    def test_bluetooth_snapshot_handles_a_machine_without_physical_radios(self):
        result=WindowsNetwork().read('bluetooth')
        self.assertIsInstance(result['radios'],list);self.assertIsInstance(result['devices'],list)

if __name__=='__main__':unittest.main()
