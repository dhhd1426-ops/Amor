# 模拟器对照

模拟器：安卓 11，x86_64,x86,arm64-v8a,armeabi-v7a,armeabi

## original

- 安装：Success
- 冷启动（毫秒，第一次是装完头一回）： 3378 2082 2028 1648 2063 1730
- 内存（KB）：启动后 171064，点按后 331671
- 随机点按（三轮）：Events injected: 1500 Events injected: 1500 Events injected: 1500 
- Amor 自己崩溃或无响应：0 次；别的进程：0 次
- 点完后 Amor 进程还在：是
- 崩溃类日志：0 行，其中 Amor 进程的 0 处

## slim

- 安装：Success
- 冷启动（毫秒，第一次是装完头一回）： 2014 1840 1790 1829 1648 1962
- 内存（KB）：启动后 157250，点按后 361835
- 随机点按（三轮）：Events injected: 1500 Events injected: 1500 Events injected: 1500 
- Amor 自己崩溃或无响应：0 次；别的进程：0 次
- 点完后 Amor 进程还在：是
- 崩溃类日志：0 行，其中 Amor 进程的 0 处
