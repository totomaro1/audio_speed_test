package com.totomaro.speedtest

import android.Manifest
import android.app.Activity
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.*
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.widget.*
import android.view.View
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : Activity() {
 data class Item(val name:String,val modified:Long,val size:Long)
 private var tree:Uri?=null
 private lateinit var folderLabel:TextView
 private lateinit var result:TextView
 private lateinit var saf:Button
 private lateinit var media:Button
 private lateinit var pick:Button
 private var busy=false
 private val reports=linkedMapOf<String,String>()
 override fun onCreate(state:Bundle?) { super.onCreate(state)
  val scroll=ScrollView(this); val layout=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(24,64,24,40) }; scroll.addView(layout); setContentView(scroll)
  fun label(s:String, size:Float=16f)=TextView(this).apply { text=s; textSize=size; setPadding(0,12,0,12); layout.addView(this) }
  fun button(s:String, action:()->Unit)=Button(this).apply { text=s; setOnClickListener { action() }; layout.addView(this) }
  label("녹음 파일 조회 속도 테스트",24f); label("읽기 전용 · M4A · 선택 폴더 바로 아래 파일만")
  pick=button("녹음 폴더 선택") { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),1) }
  folderLabel=label("폴더 미선택")
  saf=button("SAF 일괄 조회") { runTest(false) }
  media=button("MediaStore 조회") { val p=if(Build.VERSION.SDK_INT>=33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE; if(checkSelfPermission(p)!=PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(p),2) else runTest(true) }
  button("결과 복사") { (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("측정 결과",result.text)); Toast.makeText(this,"복사됨",Toast.LENGTH_SHORT).show() }
  result=label("폴더를 선택해 주세요.")
  tree=getPreferences(0).getString("tree",null)?.let(Uri::parse); updateFolder()
 }
 private fun updateFolder(){ folderLabel.text=tree?.let { DocumentsContract.getTreeDocumentId(it) } ?: "폴더 미선택" }
 override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) { super.onActivityResult(requestCode,resultCode,data); if(requestCode==1 && resultCode==RESULT_OK) { val u=data?.data?:return; try { contentResolver.takePersistableUriPermission(u,Intent.FLAG_GRANT_READ_URI_PERMISSION); tree=u; getPreferences(0).edit().putString("tree",u.toString()).apply(); reports.clear(); result.text="폴더 선택 완료"; updateFolder() } catch(e:Exception){ result.text=e.toString() } } }
 override fun onRequestPermissionsResult(r:Int,p:Array<String>,g:IntArray){ super.onRequestPermissionsResult(r,p,g); if(r==2 && g.firstOrNull()==PackageManager.PERMISSION_GRANTED) runTest(true) else if(r==2) result.text="음성 파일 접근 권한이 필요합니다." }
 private fun runTest(isMedia:Boolean){ val u=tree?:run { result.text="먼저 폴더를 선택하세요."; return }; if(busy)return; busy=true; pick.isEnabled=false; saf.isEnabled=false; media.isEnabled=false; val mode=if(isMedia) "MediaStore" else "SAF"; result.text="$mode 조회 중…"
 Thread { val report=try { measure(u,isMedia) } catch(e:Exception){ "$mode 실패: ${e.message}" }; runOnUiThread { reports[mode]=report; result.text=reports.values.joinToString("\n\n----------------\n\n"); busy=false; pick.isEnabled=true; saf.isEnabled=true; media.isEnabled=true } }.start()
 }
 private fun measure(u:Uri,isMedia:Boolean):String {
  val id=DocumentsContract.getTreeDocumentId(u); val items=ArrayList<Item>(); val start=SystemClock.elapsedRealtimeNanos(); var queryMs=0.0; var rows=0
  val uri:Uri; val cols:Array<String>; var selection:String?=null; var args:Array<String>?=null
  if(isMedia){ require(Build.VERSION.SDK_INT>=29 && u.authority=="com.android.externalstorage.documents" && id.contains(':')) { "MediaStore는 Android 10 이상 로컬 저장소 폴더만 비교할 수 있습니다." }; val volume=id.substringBefore(':'); val path=id.substringAfter(':').trim('/'); require(path.isNotEmpty()) { "하위 폴더를 선택하세요." }; uri=MediaStore.Audio.Media.getContentUri(if(volume.equals("primary",true)) "external_primary" else volume.lowercase(Locale.ROOT)); cols=arrayOf("_display_name","date_modified","_size"); selection="relative_path = ? AND _display_name LIKE ?"; args=arrayOf("$path/","%.m4a")
  } else { uri=DocumentsContract.buildChildDocumentsUriUsingTree(u,id); cols=arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_LAST_MODIFIED,DocumentsContract.Document.COLUMN_SIZE,DocumentsContract.Document.COLUMN_MIME_TYPE) }
  val cursor=contentResolver.query(uri,cols,selection,args,null)?:error("조회 결과 없음"); queryMs=(SystemClock.elapsedRealtimeNanos()-start)/1e6
  cursor.use { c-> while(c.moveToNext()){ rows++; val n=c.getString(0)?:continue; if(!n.endsWith(".m4a",true))continue; if(!isMedia && c.getString(3)==DocumentsContract.Document.MIME_TYPE_DIR)continue; items.add(Item(n,c.getLong(1)*(if(isMedia)1000L else 1L),c.getLong(2))) } }
  val readEnd=SystemClock.elapsedRealtimeNanos(); val top=items.sortedByDescending{it.modified}.take(10); val end=SystemClock.elapsedRealtimeNanos(); val fmt=SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.KOREA)
  fun ms(v:Double)=String.format(Locale.US,"%.2f ms",v)
  return buildString { appendLine(if(isMedia)"MediaStore" else "SAF"); appendLine("폴더: $id"); appendLine("조회 행: $rows / M4A: ${items.size}"); appendLine("쿼리 반환: ${ms(queryMs)}"); appendLine("전체 목록 확보: ${ms((readEnd-start)/1e6)}"); appendLine("최신 10개 정렬: ${ms((end-readEnd)/1e6)}"); appendLine("총 시간: ${ms((end-start)/1e6)}"); appendLine("최신 파일:"); top.forEachIndexed { i,f-> appendLine("${i+1}. ${f.name}\n${if(f.modified>0)fmt.format(Date(f.modified)) else "날짜 없음"} · ${f.size} B") }; if(isMedia)appendLine("※ 미디어 DB 미등록 파일은 누락될 수 있음") }
 }
}
