package com.pataca.moondrop;

import android.bluetooth.*;
import android.content.Context;
import android.os.SystemClock;
import android.util.Log;
import java.io.*;
import java.util.UUID;
import java.util.concurrent.*;

/** Only ST2 ANC over RFCOMM, GAIA v4. No metadata writes or other features. */
final class AncConnection implements AutoCloseable {
 interface Listener { void state(int index, boolean ready); void battery(int left,int right); }
 private final Context context;
 private final Listener listener;
 private static final Object SESSION_LOCK=new Object();
 private static BluetoothSocket sharedSocket;
 private static String sharedAddress;
 private static int owners;
 private static long lastBatteryRead;
 private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor();
 private final ScheduledExecutorService watchdog=Executors.newSingleThreadScheduledExecutor();
 private volatile boolean closed;
 private volatile boolean diagnosticSeriesActive;
 private String address;
 private int confirmed=-1;
 AncConnection(Context context,Listener listener){
  this.context=context;this.listener=listener;
  synchronized(SESSION_LOCK){owners++;}
  worker.scheduleWithFixedDelay(()->{if(address!=null)try{runBatteryPoll();}catch(Exception e){Log.w("MoondropBattery","GAIA read failed: "+e);}},15,15,TimeUnit.MINUTES);
 }
 void refresh(String target){worker.execute(()->{
  if(address!=null&&!address.equals(target)){Log.w("MoondropANC","Rejected different device");return;}
  address=target;run(-1);
 });}
 void select(String target,int index){worker.execute(()->{
  if(address==null||!address.equals(target))return;
  run(index);
 });}
 private void run(int requested){
  if(closed)return;
  synchronized(SESSION_LOCK){try {
   if(sharedAddress!=null&&!sharedAddress.equals(address))throw new IOException("A different headset owns the RFCOMM session");
   boolean justConnected=sharedSocket==null||!sharedSocket.isConnected();
   if(justConnected){connect();sharedAddress=address;confirmed=query();Log.i("MoondropANC","INITIAL_CONFIRMED index="+confirmed);}
   if(requested>=0){
    listener.state(confirmed,false);
    int value=new int[]{1,4,2}[requested];
    send(4,new byte[]{(byte)value});
    // Firmware applies ANC asynchronously; never resend SET to compensate.
    long settleDeadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
    int actual;
    do {Thread.sleep(400);actual=query();}
    while(actual!=requested&&System.nanoTime()<settleDeadline);
    confirmed=actual;
    if(actual!=requested)Log.w("MoondropANC","SET_MISMATCH requested="+requested+" actual="+actual);
    else Log.i("MoondropANC","SET_CONFIRMED index="+actual);
   }else if(!justConnected)confirmed=query();
   listener.state(confirmed,true);
   if(justConnected){try{queryBatteries();lastBatteryRead=System.currentTimeMillis();}catch(Exception e){Log.w("MoondropBattery","Initial GAIA battery read failed: "+e);}if(!diagnosticSeriesActive)scheduleTwsBatteryRetry(address);}
  }catch(Exception e){
   Log.w("MoondropANC","Connection/query failed: "+e);
   disconnect();listener.state(confirmed,false);
  }}
 }
 private void runBatteryPoll()throws Exception{synchronized(SESSION_LOCK){if(closed||sharedSocket==null||!sharedSocket.isConnected())return;if(System.currentTimeMillis()-lastBatteryRead<TimeUnit.MINUTES.toMillis(14))return;queryBatteries();lastBatteryRead=System.currentTimeMillis();}}
 private void scheduleTwsBatteryRetry(String target){try{worker.schedule(()->{synchronized(SESSION_LOCK){if(closed||sharedSocket==null||!sharedSocket.isConnected()||sharedAddress==null||!target.equalsIgnoreCase(sharedAddress)){Log.i("MoondropBattery","delayed TWS retry skipped; session changed");return;}try{Log.i("MoondropBattery","delayed TWS battery retry after 2 s");queryBatteries();lastBatteryRead=System.currentTimeMillis();}catch(Exception e){Log.w("MoondropBattery","delayed TWS battery retry failed: "+e);}}},2,TimeUnit.SECONDS);}catch(RejectedExecutionException ignored){}}
 /** Capture baseline plus 2/5/10 s on the shared session; reuse an existing socket or establish one app session only. */
 void diagnosticBatterySeries(String expectedAddress,String scenario){worker.execute(()->{diagnosticSeriesActive=true;try{long started=SystemClock.elapsedRealtime();address=expectedAddress;boolean reused=sharedSocket!=null&&sharedSocket.isConnected();Log.i("MoondropBattery","DIAG_SERIES_BEGIN scenario="+scenario+" existingRFCOMM="+reused);
  run(-1);synchronized(SESSION_LOCK){if(closed||sharedSocket==null||!sharedSocket.isConnected()||!expectedAddress.equalsIgnoreCase(sharedAddress)){Log.w("MoondropBattery","DIAG_SERIES_ABORT scenario="+scenario+" result=NO_SESSION");return;}
   long[] points={0,2000,5000,10000};for(long point:points){long remain=started+point-SystemClock.elapsedRealtime();if(remain>0)try{Thread.sleep(remain);}catch(InterruptedException e){Thread.currentThread().interrupt();return;}
    Log.i("MoondropBattery","DIAG_POINT scenario="+scenario+" elapsedMs="+(SystemClock.elapsedRealtime()-started)+(point==0&&!reused?" baseline=CONNECT_QUERY":""));if(point==0&&!reused)continue;try{queryBatteries();lastBatteryRead=System.currentTimeMillis();}catch(Exception e){Log.w("MoondropBattery","DIAG_POINT_FAILED scenario="+scenario+" elapsedMs="+(SystemClock.elapsedRealtime()-started)+" "+e);}
   }
   Log.i("MoondropBattery","DIAG_SERIES_END scenario="+scenario+" result=COMPLETE existingSessionReused="+reused);
  }}finally{diagnosticSeriesActive=false;}});}
 private void connect() throws Exception {
  BluetoothAdapter adapter=context.getSystemService(BluetoothManager.class).getAdapter();
  if(adapter==null||!adapter.isEnabled())throw new IOException("Bluetooth disabled");
  BluetoothDevice device=adapter.getRemoteDevice(address);
  if(device.getBondState()!=BluetoothDevice.BOND_BONDED||!"Space Travel 2".equalsIgnoreCase(device.getName()))throw new IOException("Expected bonded Space Travel 2");
  IOException last=null;
  for(String uuid:new String[]{"00001101-0000-1000-8000-00805f9b34fb","00001107-d102-11e1-9b23-00025b00a5a5"}){
   if(closed)throw new IOException("Closed");
   BluetoothSocket candidate=device.createRfcommSocketToServiceRecord(UUID.fromString(uuid));sharedSocket=candidate;
   ScheduledFuture<?> timeout=watchdog.schedule(()->{try{candidate.close();}catch(IOException ignored){}},8,TimeUnit.SECONDS);
   try{candidate.connect();Log.i("MoondropANC","RFCOMM_CONNECTED uuid="+uuid);return;}
   catch(IOException e){last=e;disconnect();}
   finally{timeout.cancel(false);}
  }
  throw last;
 }
 private void send(int command,byte[] payload)throws IOException{
  sendCode(0x1000|command,payload);
 }
 private void sendCode(int code,byte[] payload)throws IOException{
  byte[] frame=new byte[8+payload.length];
  frame[0]=(byte)255;frame[1]=4;frame[3]=(byte)payload.length;frame[5]=0x1d;frame[6]=(byte)(code>>8);frame[7]=(byte)code;
  System.arraycopy(payload,0,frame,8,payload.length);
  sharedSocket.getOutputStream().write(frame);sharedSocket.getOutputStream().flush();
  Log.i("MoondropANC","TX "+hex(frame));
 }
 private int readByte(InputStream input,long deadline)throws Exception{
  while(!closed&&System.nanoTime()<deadline){
   if(input.available()>0){int value=input.read();if(value<0)throw new EOFException();return value;}
   Thread.sleep(15);
  }
  throw new IOException("GAIA response timeout");
 }
 private int query()throws Exception{
  send(3,new byte[0]);
  long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
  while(true){
   byte[] frame=readFrame(deadline);byte[] header=java.util.Arrays.copyOf(frame,8);int len=frame.length-8;
   Log.i("MoondropANC","RX "+hex(frame));
   int code=((header[6]&255)<<8)|(header[7]&255);
   if((code>>9)==8&&((code>>7)&3)==3)throw new IOException("ANC command rejected: "+hex(frame));
   if(code==0x1103){
    // ST2 returns additional fields; both reference parsers use the first byte.
    if(len<1||(frame[8]&255)>2)throw new IOException("Invalid ANC state");
    return new int[]{0,2,1}[frame[8]&255];
   }
  }
 }
 private byte[] readFrame(long deadline)throws Exception{
  InputStream input=sharedSocket.getInputStream();
  while(readByte(input,deadline)!=255){}
  byte[] frame=new byte[8];frame[0]=(byte)255;
  for(int i=1;i<8;i++)frame[i]=(byte)readByte(input,deadline);
  if(frame[1]!=4||frame[2]!=0||frame[4]!=0||frame[5]!=0x1d)throw new IOException("Unexpected GAIA v4 header: "+hex(frame));
  int len=frame[3]&255;byte[] full=java.util.Arrays.copyOf(frame,8+len);
  for(int i=8;i<full.length;i++)full[i]=(byte)readByte(input,deadline);
  Log.i("MoondropGAIA","RX "+hex(full));return full;
 }
 private byte[] commandResponse(int command,int expected)throws Exception{
  sendCode(command,new byte[0]);long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
  while(true){byte[] frame=readFrame(deadline);int code=((frame[6]&255)<<8)|(frame[7]&255);
   if(code==expected)return java.util.Arrays.copyOfRange(frame,8,frame.length);
   if((code>>9)==0x0d&&((code>>7)&3)==3)throw new IOException("GAIA battery command rejected: "+hex(frame));
  }
 }
 private void queryBatteries()throws Exception{
  if(sharedSocket==null||!sharedSocket.isConnected())return;
  byte[] ids=commandResponse(0x1a00,0x1b00);boolean left=false,right=false;
  for(byte b:ids){left|=(b&255)==1;right|=(b&255)==2;}
  Log.i("MoondropBattery","SUPPORTED_IDS "+hex(ids));
  if(!left&&!right)return;
  byte[] request=new byte[(left?1:0)+(right?1:0)];int at=0;if(left)request[at++]=1;if(right)request[at]=2;
  sendCode(0x1a01,request);long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);int l=-1,r=-1;
  while(true){byte[] frame=readFrame(deadline);int code=((frame[6]&255)<<8)|(frame[7]&255);if(code!=0x1b01)continue;
   byte[] data=java.util.Arrays.copyOfRange(frame,8,frame.length);
   for(int i=0;i+1<data.length;i+=2){int id=data[i]&255,value=data[i+1]&255;if(value>=1&&value<=100){if(id==1)l=value;if(id==2)r=value;}}
   break;
  }
  Log.i("MoondropBattery","REAL_LEVELS left="+l+" right="+r+" (0/FF/absent are unknown)");
  listener.battery(l,r);
 }
 private static String hex(byte[] bytes){StringBuilder s=new StringBuilder();for(byte b:bytes)s.append(String.format("%02X ",b&255));return s.toString().trim();}
 private void disconnect(){BluetoothSocket s=sharedSocket;sharedSocket=null;sharedAddress=null;if(s!=null)try{s.close();}catch(IOException ignored){}}
 public void close(){closed=true;worker.shutdownNow();watchdog.shutdownNow();synchronized(SESSION_LOCK){owners=Math.max(0,owners-1);if(owners==0)disconnect();}}
}
