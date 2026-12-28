//! The two JNI calls carry UTF-8 data or the bundled page scripts.
use jni::objects::{JByteArray, JClass};
use jni::sys::jbyteArray;
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::ptr;
use zeroize::Zeroizing;

fn reply(env: &JNIEnv<'_>, bytes: &[u8]) -> jbyteArray {
    env.byte_array_from_slice(bytes)
        .map(|array| array.into_raw())
        .unwrap_or(ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_dev_cx_study_platform_Native_pageScript(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    probe: jni::sys::jboolean,
) -> jbyteArray {
    let source = if probe == 0 {
        crate::web::BODY
    } else {
        crate::web::PROBE
    };
    reply(&env, source.as_bytes())
}

#[no_mangle]
pub extern "system" fn Java_dev_cx_study_platform_Native_engine<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    request: JByteArray<'local>,
) -> jbyteArray {
    let output = catch_unwind(AssertUnwindSafe(|| {
        let bytes = Zeroizing::new(env.convert_byte_array(&request).ok()?);
        Some(Zeroizing::new(crate::engine::dispatch(&bytes)))
    }));
    match output {
        Ok(Some(data)) => reply(&env, &data),
        _ => ptr::null_mut(),
    }
}
