# Nubia-Camera-Fix

本软件由100%DeepSeek V4.1 Flash编写

支持NX737J（努比亚z70sultra摄影师版），其他型号不保证可用性。

NubiaCameraFix  在 SystemUl进程里监听前置摄像头:前摄被占用时,写入系统原生的front_camera_work,让SystemUl自己显示屏下镜头黑圈。它不依赖前台服务,也不会因为关掉那个App而失效。

启用步骤<br>
1.安装这个APK。<br>
2.打开LSPosed  →模块→启用“NubiaCameraFix”<br>
3.作用域勾选“系统界面(com.android.systemui)”<br>
4.重启手机,或至少重启SystemUI<br>
5.打开LSPosed日志,确保没有NubiaCameraFix的报错
