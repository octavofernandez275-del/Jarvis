// Puente entre Kotlin (MnnNativo) y MNN-LLM. Un motor por puntero; Kotlin no lo usa desde dos hilos a la vez.
#include <jni.h>
#include <memory>
#include <string>
#include <streambuf>
#include <ostream>
#include <llm/llm.hpp>

using MNN::Transformer::Llm;
using MNN::Transformer::ChatMessages;

namespace {
// junta los bytes que escribe MNN; solo se entregan caracteres UTF-8 completos
struct Acumulador : std::streambuf {
    std::string datos;
    int overflow(int c) override { if (c != EOF) datos.push_back(static_cast<char>(c)); return c; }
    std::streamsize xsputn(const char* s, std::streamsize n) override { datos.append(s, n); return n; }
    size_t completos() const {
        size_t n = datos.size(), i = n;
        for (int atras = 0; atras < 4 && i > 0; ++atras) {
            unsigned char b = datos[--i];
            if (b < 0x80) return n;
            if (b >= 0xC0) {
                size_t largo = b >= 0xF0 ? 4 : b >= 0xE0 ? 3 : 2;
                return n - i >= largo ? n : i;
            }
        }
        return n;
    }
};

std::string aTexto(JNIEnv* env, jbyteArray a) {
    std::string s(env->GetArrayLength(a), '\0');
    env->GetByteArrayRegion(a, 0, s.size(), reinterpret_cast<jbyte*>(&s[0]));
    return s;
}

// false = Kotlin pidió parar (o lanzó una excepción)
bool entregar(JNIEnv* env, jobject oyente, jmethodID metodo, Acumulador& buf, bool todo) {
    size_t n = todo ? buf.datos.size() : buf.completos();
    if (n == 0) return true;
    jbyteArray bytes = env->NewByteArray(n);
    if (!bytes) return false;
    env->SetByteArrayRegion(bytes, 0, n, reinterpret_cast<const jbyte*>(buf.datos.data()));
    jboolean seguir = env->CallBooleanMethod(oyente, metodo, bytes);
    env->DeleteLocalRef(bytes);
    buf.datos.erase(0, n);
    return !env->ExceptionCheck() && seguir;
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_octavo_jarvis_MnnNativo_cargar(JNIEnv* env, jobject, jbyteArray ruta, jbyteArray config) {
    try {
        std::unique_ptr<Llm, void (*)(Llm*)> llm(Llm::createLLM(aTexto(env, ruta)), Llm::destroy);
        if (!llm || !llm->set_config(aTexto(env, config)) || !llm->load()) return 0;
        return reinterpret_cast<jlong>(llm.release());
    } catch (...) { return 0; }
}

extern "C" JNIEXPORT void JNICALL
Java_com_octavo_jarvis_MnnNativo_liberar(JNIEnv*, jobject, jlong motor) {
    if (motor) Llm::destroy(reinterpret_cast<Llm*>(motor));
}

// devuelve {tokens de entrada, tokens generados, prefill_us, decode_us, estado}
extern "C" JNIEXPORT jlongArray JNICALL
Java_com_octavo_jarvis_MnnNativo_generar(JNIEnv* env, jobject, jlong motor, jobjectArray roles,
                                          jobjectArray textos, jint tope, jobject oyente) {
    auto* llm = reinterpret_cast<Llm*>(motor);
    if (!llm) return nullptr;
    jmethodID metodo = env->GetMethodID(env->GetObjectClass(oyente), "trozo", "([B)Z");
    if (!metodo) return nullptr;
    try {
        ChatMessages mensajes;
        for (jsize i = 0; i < env->GetArrayLength(roles); ++i) {
            auto r = static_cast<jbyteArray>(env->GetObjectArrayElement(roles, i));
            auto t = static_cast<jbyteArray>(env->GetObjectArrayElement(textos, i));
            mensajes.emplace_back(aTexto(env, r), aTexto(env, t));
            env->DeleteLocalRef(r);
            env->DeleteLocalRef(t);
        }
        llm->reset();                                  // cada petición trae su conversación entera
        Acumulador buf;
        std::ostream salida(&buf);
        llm->response(mensajes, &salida, "", 0);       // solo lee el prompt
        const auto* c = llm->getContext();
        bool seguir = entregar(env, oyente, metodo, buf, false);
        int hechos = 0;
        while (seguir && hechos < tope && !llm->stoped() &&
               c->status != MNN::Transformer::LlmStatus::INTERNAL_ERROR) {
            llm->generate(1);
            ++hechos;
            seguir = entregar(env, oyente, metodo, buf, false);
        }
        if (seguir) entregar(env, oyente, metodo, buf, true);
        if (env->ExceptionCheck()) return nullptr;
        jlong v[5] = {c->prompt_len, c->gen_seq_len, c->prefill_us, c->decode_us,
                      seguir ? static_cast<jlong>(c->status) : 3};
        jlongArray r = env->NewLongArray(5);
        env->SetLongArrayRegion(r, 0, 5, v);
        return r;
    } catch (...) { return nullptr; }
}
