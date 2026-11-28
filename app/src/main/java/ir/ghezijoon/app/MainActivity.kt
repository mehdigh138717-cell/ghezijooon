package ir.ghezijoon.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.lifecycleScope
import ir.ghezijoon.app.data.Medication
import ir.ghezijoon.app.util.DateUtils
import ir.ghezijoon.app.util.InputUtils
import ir.ghezijoon.app.util.LoveMessages
import ir.ghezijoon.app.ui.AppDesign
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import java.time.LocalDate

private val Cream=Color(0xFFFBF7F0); private val Gold=Color(0xFF9A7047); private val Ink=Color(0xFF443A31); private val Rose=Color(0xFFB97878)

class MainActivity:ComponentActivity() {
    private val notifPermission=registerForActivityResult(ActivityResultContracts.RequestPermission()){}
    override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState); if(Build.VERSION.SDK_INT>=33)notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        val app=application as GheziJoonApp
        lifecycleScope.launch { try { app.scheduler.scheduleAll() } catch (e: Exception) { ir.ghezijoon.app.alarm.AlarmDiagnostics.error(this@MainActivity,"main_schedule_restore_failed",error=e) } }
        setContent { MaterialTheme(colorScheme=lightColorScheme(primary=Gold,background=Cream,surface=Color.White,secondary=Rose), typography=AppDesign.typography) { AppScreen(app) } }
    }
}

@Composable private fun AppScreen(app:GheziJoonApp) {
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf(0) }; var meds by remember { mutableStateOf(emptyList<Medication>()) }; var edit by remember { mutableStateOf<Medication?>(null) }; var add by remember { mutableStateOf(false) }
    var clock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); clock=System.currentTimeMillis() } }
    val today=remember(clock) { DateUtils.dayRange() }; var logs by remember { mutableStateOf(emptyList<ir.ghezijoon.app.data.DoseLog>()) }
    LaunchedEffect(Unit) { app.repository.observeMedications().collectLatest { meds=it } }
    LaunchedEffect(today.first) { app.repository.observeLogs(today.first,today.second).collectLatest { logs=it } }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Scaffold(containerColor=Cream, bottomBar={ NavigationBar(containerColor=Color.White) { listOf("خانه","داروها","گزارش","تنظیمات").forEachIndexed { i,s -> NavigationBarItem(selected=page==i,onClick={page=i},icon={ Icon(listOf(Icons.Default.Home,Icons.Default.Favorite,Icons.Default.List,Icons.Default.Settings)[i],null) },label={Text(s)}) } } }, floatingActionButton={ if(page==1) FloatingActionButton(onClick={add=true},containerColor=Gold,contentColor=Color.White){Icon(Icons.Default.Add,"افزودن دارو")} }) { padding ->
            when(page) {
                0 -> HomePage(Modifier.padding(padding),meds,logs,clock,onAdd={add=true})
                1 -> MedicationPage(Modifier.padding(padding),meds,{edit=it},{ m-> scope.launch { app.scheduler.scheduleMedication(m.copy(enabled=false)); app.repository.delete(m) } },{ m-> scope.launch { app.repository.save(m.copy(enabled=!m.enabled)); app.scheduler.scheduleMedication(m.copy(enabled=!m.enabled)) } })
                2 -> ReportPage(Modifier.padding(padding),logs)
                else -> SettingsPage(Modifier.padding(padding),app)
            }
        }
    }
    if(add||edit!=null) MedicationEditor(edit, onClose={add=false;edit=null}, onSave={m-> scope.launch { val id=app.repository.save(m); val saved=if(id==m.id)m else m.copy(id=id); app.scheduler.scheduleMedication(saved) }; add=false;edit=null })
}

@Composable private fun HomePage(modifier:Modifier,meds:List<Medication>,logs:List<ir.ghezijoon.app.data.DoseLog>,now:Long,onAdd:()->Unit){
    val context=androidx.compose.ui.platform.LocalContext.current
    val visibleLogs=logs.filter { it.status != "CANCELLED" }; val done=visibleLogs.count{it.status=="TAKEN"}; val total=visibleLogs.size; val pending=visibleLogs.count{it.status=="PENDING"}
    LazyColumn(modifier.fillMaxSize().padding(horizontal=20.dp),contentPadding=PaddingValues(top=24.dp,bottom=28.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
        item { Text("سلام مامان قشنگم ❤️",fontSize=27.sp,fontWeight=FontWeight.Bold,color=Ink); Text("${DateUtils.jalaliToday()} • ${DateUtils.time(context,now)}",fontSize=16.sp,color=Gold) }
        item { Card(shape=RoundedCornerShape(26.dp),colors=CardDefaults.cardColors(containerColor=Color(0xFFF1E5D6)),modifier=Modifier.fillMaxWidth()) { Column(Modifier.padding(22.dp)) { Text(LoveMessages.forToday(),fontSize=19.sp,fontWeight=FontWeight.Medium,color=Ink); Spacer(Modifier.height(10.dp)); Text("هر روز یک یادآوری تازه از عشق ما به توست.",fontSize=16.sp,color=Ink) } } }
        item { Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) { StatCard("انجام‌شده",done.toString(),Color(0xFFE9F0E5),Modifier.weight(1f)); StatCard("باقی‌مانده",pending.toString(),Color(0xFFF7E9E6),Modifier.weight(1f)) } }
        item { Card(shape=RoundedCornerShape(24.dp),colors=CardDefaults.cardColors(containerColor=Color.White),modifier=Modifier.fillMaxWidth()) { Column(Modifier.padding(20.dp)) { Text("پیشرفت امروز",fontSize=18.sp,fontWeight=FontWeight.Bold,color=Ink); Spacer(Modifier.height(12.dp)); LinearProgressIndicator(progress={if(total==0)0f else done.toFloat()/total},modifier=Modifier.fillMaxWidth().height(10.dp),color=Gold,trackColor=Color(0xFFEDE3D7)); Spacer(Modifier.height(8.dp)); Text("$done از $total نوبت",color=Gold) } } }
        item { Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween,modifier=Modifier.fillMaxWidth()) { Text("برنامه داروهای امروز",fontSize=20.sp,fontWeight=FontWeight.Bold,color=Ink); TextButton(onClick=onAdd){Text("افزودن +",color=Gold)} } }
        if(meds.isEmpty()) item { EmptyCard("هنوز دارویی ثبت نشده","با افزودن دارو، یادآوری‌های روزانه‌ات را اینجا می‌بینی.",onAdd) }
        items(meds.filter{it.enabled}) { m-> MedicationRow(m, onClick={}) }
    }
}
@Composable private fun StatCard(title:String,value:String,bg:Color,modifier:Modifier){Card(modifier,shape=RoundedCornerShape(22.dp),colors=CardDefaults.cardColors(containerColor=bg)){Column(Modifier.padding(18.dp)){Text(value,fontSize=30.sp,fontWeight=FontWeight.Bold,color=Ink);Text(title,fontSize=15.sp,color=Ink)}}}

@Composable private fun MedicationPage(modifier:Modifier,meds:List<Medication>,onEdit:(Medication)->Unit,onDelete:(Medication)->Unit,onToggle:(Medication)->Unit){
    Column(modifier.fillMaxSize().padding(horizontal=20.dp)) { Text("داروهای من",fontSize=27.sp,fontWeight=FontWeight.Bold,color=Ink,modifier=Modifier.padding(top=24.dp,bottom=14.dp)); if(meds.isEmpty()) EmptyCard("دارویی ثبت نشده","برای شروع، دکمهٔ + را بزنید."); LazyColumn(verticalArrangement=Arrangement.spacedBy(12.dp),contentPadding=PaddingValues(bottom=90.dp)){items(meds){m->Card(shape=RoundedCornerShape(22.dp),colors=CardDefaults.cardColors(containerColor=Color.White)){Column(Modifier.padding(16.dp)){Row(verticalAlignment=Alignment.CenterVertically){Text(m.emoji,fontSize=30.sp); Spacer(Modifier.width(12.dp)); Column(Modifier.weight(1f)){Text(m.name,fontSize=19.sp,fontWeight=FontWeight.Bold,color=Ink);Text("${m.dosage}  •  ${m.timeList().joinToString("، ")}",color=Gold)}; Switch(m.enabled,{onToggle(m)})}; Row(horizontalArrangement=Arrangement.End,modifier=Modifier.fillMaxWidth()){TextButton(onClick={onEdit(m)}){Text("ویرایش")};TextButton(onClick={onDelete(m)}){Text("حذف",color=Rose)}}}}}} }
}
@Composable private fun MedicationRow(m:Medication,onClick:()->Unit){Card(onClick=onClick,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(20.dp),colors=CardDefaults.cardColors(containerColor=Color.White)){Row(Modifier.padding(17.dp),verticalAlignment=Alignment.CenterVertically){Text(m.emoji,fontSize=30.sp);Spacer(Modifier.width(14.dp));Column(Modifier.weight(1f)){Text(m.name,fontSize=18.sp,fontWeight=FontWeight.SemiBold,color=Ink);Text(m.dosage,color=Gold)};Text(m.timeList().firstOrNull()?:"",fontSize=17.sp,color=Ink)}}}
@Composable private fun EmptyCard(title:String,body:String,action:(()->Unit)?=null){Card(shape=RoundedCornerShape(22.dp),colors=CardDefaults.cardColors(containerColor=Color.White),modifier=Modifier.fillMaxWidth()){Column(Modifier.padding(22.dp),horizontalAlignment=Alignment.CenterHorizontally){Text("🌼",fontSize=36.sp);Text(title,fontSize=19.sp,fontWeight=FontWeight.Bold,color=Ink);Text(body,color=Ink);if(action!=null) TextButton(onClick=action){Text("افزودن دارو")}}}}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable private fun MedicationEditor(initial:Medication?,onClose:()->Unit,onSave:(Medication)->Unit){
    var name by remember { mutableStateOf(initial?.name?:"") }; var dosage by remember { mutableStateOf(initial?.dosage?:"") }; var times by remember { mutableStateOf(initial?.times?:"08:00") }; var notes by remember { mutableStateOf(initial?.notes?:"") }; var emoji by remember { mutableStateOf(initial?.emoji?:"💊") }; var start by remember { mutableStateOf(initial?.startDate?: LocalDate.now().toString()) }; var end by remember { mutableStateOf(initial?.endDate?:"") }; var days by remember { mutableIntStateOf(initial?.weekdays?:127) }; var error by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest=onClose, title={Text(if(initial==null)"افزودن دارو" else "ویرایش دارو")}, text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) { OutlinedTextField(name,{name=it},label={Text("نام دارو")},singleLine=true);OutlinedTextField(dosage,{dosage=it},label={Text("مقدار / دوز")},singleLine=true);OutlinedTextField(times,{times=it},label={Text("ساعت‌ها (مثلاً 08:00 , 20:00)")},singleLine=true);OutlinedTextField(start,{start=it},label={Text("تاریخ شروع (شمسی 1405/09/06 یا میلادی)")},singleLine=true);OutlinedTextField(end,{end=it},label={Text("تاریخ پایان (اختیاری)")},singleLine=true);Text("روزهای هفته");FlowRow(horizontalArrangement=Arrangement.spacedBy(4.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){ (0..6).forEach { i-> FilterChip(selected=(days and (1 shl i))!=0,onClick={days=days xor (1 shl i)},label={Text(listOf("ش","ی","د","س","چ","پ","ج")[i])},modifier=Modifier.heightIn(min=48.dp)) } };OutlinedTextField(emoji,{emoji=it},label={Text("نشانه یا ایموجی")},singleLine=true);OutlinedTextField(notes,{notes=it},label={Text("یادداشت")});if(error.isNotBlank())Text(error,color=Rose) } }, confirmButton={TextButton(onClick={val parsed=InputUtils.parseTimes(times);val startDate=InputUtils.parseDate(start);val endDate=if(end.isBlank()) null else InputUtils.parseDate(end);if(name.isBlank())error="نام دارو را وارد کنید" else if(parsed==null)error="ساعت را مثل 08:30 بنویسید (چند ساعت را با ویرگول جدا کنید)" else if(days==0)error="حداقل یک روز را انتخاب کنید" else if(startDate==null||(end.isNotBlank()&&endDate==null))error="تاریخ را شمسی (1405/09/06) یا میلادی (2026-11-27) وارد کنید" else if(endDate!=null&&endDate.isBefore(startDate))error="تاریخ پایان نباید قبل از تاریخ شروع باشد" else onSave(Medication(id=initial?.id?:0,name=name.trim(),dosage=dosage.trim(),times=parsed.joinToString(","),weekdays=days,startDate=startDate.toString(),endDate=endDate?.toString()?:"",notes=notes.trim(),emoji=emoji.ifBlank{"💊"}))}){Text("ذخیره")}}, dismissButton={TextButton(onClick=onClose){Text("انصراف")}})
}

@Composable private fun ReportPage(modifier:Modifier,logs:List<ir.ghezijoon.app.data.DoseLog>){val context=androidx.compose.ui.platform.LocalContext.current;val visible=logs.filter { it.status != "CANCELLED" }; Column(modifier.fillMaxSize().padding(20.dp)){Text("گزارش امروز",fontSize=27.sp,fontWeight=FontWeight.Bold,color=Ink);Spacer(Modifier.height(16.dp));val taken=visible.count{it.status=="TAKEN"};val declined=visible.count{it.status=="DECLINED"};val pending=visible.count{it.status=="PENDING"};Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){StatCard("مصرف‌شده",taken.toString(),Color(0xFFE9F0E5),Modifier.weight(1f));StatCard("نخوردم",declined.toString(),Color(0xFFF7E9E6),Modifier.weight(1f));StatCard("بی‌پاسخ",pending.toString(),Color(0xFFF1E5D6),Modifier.weight(1f))};Spacer(Modifier.height(20.dp));Text("سوابق نوبت‌ها",fontSize=19.sp,fontWeight=FontWeight.Bold,color=Ink);LazyColumn(verticalArrangement=Arrangement.spacedBy(10.dp)){items(visible){l->Card(shape=RoundedCornerShape(18.dp),colors=CardDefaults.cardColors(containerColor=Color.White)){Row(Modifier.fillMaxWidth().padding(16.dp),verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text(l.medicationName,fontWeight=FontWeight.Bold);Text(DateUtils.time(context,l.scheduledAt),color=Gold);val snoozes=l.note.split('|').count{it.startsWith("SNOOZE:")};if(snoozes>0)Text("به تعویق افتاد: $snoozes بار",fontSize=12.sp,color=Rose)};Text(when(l.status){"TAKEN"->"مصرف شد ❤️";"DECLINED"->"نخوردم";else->"بی‌پاسخ"},color=if(l.status=="TAKEN")Gold else Ink)}}}}} }

@Composable private fun SettingsPage(modifier: Modifier, app: GheziJoonApp) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val alarmManager = context.getSystemService(android.app.AlarmManager::class.java)
    val notificationManager = context.getSystemService(android.app.NotificationManager::class.java)
    var diagnostics by remember { mutableStateOf(ir.ghezijoon.app.alarm.AlarmDiagnostics.snapshot(context)) }
    val exactAllowed = Build.VERSION.SDK_INT < 31 || alarmManager.canScheduleExactAlarms()
    val notificationsAllowed = Build.VERSION.SDK_INT < 33 || notificationManager.areNotificationsEnabled()

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text("تنظیمات", fontSize = 27.sp, fontWeight = FontWeight.Bold, color = Ink)
        Spacer(Modifier.height(16.dp))
        Card(shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("یادآوری‌ها", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("صدای هشدار و گفتار فارسی", color = Ink)
                Text("برای زمان‌بندی دقیق، دسترسی آلارم دقیق را فعال کنید. در گوشی‌های Xiaomi نیز از تنظیمات برنامه، باتری را روی «بدون محدودیت» بگذارید.", color = Gold)
                Text(if (exactAllowed) "دسترسی آلارم دقیق: فعال" else "دسترسی آلارم دقیق: فعال نشده؛ زمان آلارم ممکن است با تأخیر اجرا شود.", color = if (exactAllowed) Color(0xFF55714D) else Rose)
                Text(if (notificationsAllowed) "اعلان‌ها: فعال" else "اعلان‌ها خاموش‌اند؛ اعلان قفل‌صفحه را در تنظیمات فعال کنید.", color = if (notificationsAllowed) Color(0xFF55714D) else Rose)
                Button(
                    onClick = {
                        val settingsIntent = if (Build.VERSION.SDK_INT >= 31) {
                            android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, android.net.Uri.parse("package:${context.packageName}"))
                        } else {
                            android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}"))
                        }
                        runCatching { context.startActivity(settingsIntent) }
                            .onFailure { ir.ghezijoon.app.alarm.AlarmDiagnostics.error(context, "open_exact_alarm_settings_failed", error = it) }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Gold)
                ) { Text("مدیریت مجوز آلارم دقیق") }
                OutlinedButton(
                    onClick = {
                        runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}"))) }
                            .onFailure { ir.ghezijoon.app.alarm.AlarmDiagnostics.error(context, "open_app_settings_failed", error = it) }
                    }
                ) { Text("اعلان‌ها و باتری در تنظیمات برنامه") }
                if (Build.VERSION.SDK_INT >= 34) {
                    OutlinedButton(
                        onClick = {
                            runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, android.net.Uri.parse("package:${context.packageName}"))) }
                                .onFailure { ir.ghezijoon.app.alarm.AlarmDiagnostics.error(context, "open_fullscreen_settings_failed", error = it) }
                        }
                    ) { Text("اجازهٔ نمایش تمام‌صفحه") }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Card(shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("آزمون و عیب‌یابی", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Ink)
                Text("آزمون‌های صدا و گفتار فوری هستند. آزمون آلارم از AlarmManager واقعی استفاده می‌کند و پس از ۶۰ ثانیه اجرا می‌شود.", color = Ink)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { ir.ghezijoon.app.service.AlarmAudioService.startDiagnostic(context, "sound") }, modifier = Modifier.weight(1f)) { Text("آزمون صدا") }
                    OutlinedButton(onClick = { ir.ghezijoon.app.service.AlarmAudioService.startDiagnostic(context, "voice") }, modifier = Modifier.weight(1f)) { Text("آزمون گفتار") }
                }
                Button(
                    onClick = {
                        app.scheduler.scheduleTestAlarm()
                        diagnostics = ir.ghezijoon.app.alarm.AlarmDiagnostics.snapshot(context)
                        android.widget.Toast.makeText(context, "آلارم واقعی تا ۶۰ ثانیه‌ی دیگر برایت اجرا می‌شود.", android.widget.Toast.LENGTH_LONG).show()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Gold)
                ) { Text("تنظیم آزمون آلارم ۶۰ ثانیه‌ای") }
                Text(diagnostics, color = Ink, fontSize = 13.sp)
                TextButton(onClick = { diagnostics = ir.ghezijoon.app.alarm.AlarmDiagnostics.snapshot(context) }) { Text("تازه‌سازی وضعیت", color = Gold) }
            }
        }
        Spacer(Modifier.height(14.dp))
        Text("اطلاعات دارو فقط روی همین دستگاه ذخیره می‌شود.", color = Ink)
        Text("قزی جون • نسخه ۱.۳.۱", color = Gold)
    }
}
