<template>
  <section class="access-message">
    <h1 class="page-title">无法访问此页面</h1>
    <p>当前账号没有访问权限，或暂时无法加载权限。</p>
    <router-link to="/">返回场馆列表</router-link>
  </section>
</template>

<style scoped>
.access-message { display: grid; gap: 12px; }
</style>
