package dev.pocketsubstrate.ipc;
oneway interface IReply { void result(String value, String error); void progress(String chunk); }
