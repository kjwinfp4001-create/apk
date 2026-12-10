"""맥 화면 깨짐 진단용: python3 alpha_test.py  (결과 3줄을 보내 주세요)"""
import os
os.environ.setdefault("SDL_VIDEODRIVER", "dummy") if os.environ.get("ALPHA_HEADLESS") else None
import pygame
pygame.init()
pygame.display.set_mode((100, 100))
print("pygame", pygame.version.ver, "SDL", pygame.get_sdl_version(), "driver", pygame.display.get_driver())
base = pygame.Surface((10, 10)); base.fill((0, 0, 200))
s = pygame.Surface((10, 10), pygame.SRCALPHA)
pygame.draw.polygon(s, (255, 0, 0, 34), [(0, 0), (9, 0), (9, 9), (0, 9)])
b1 = base.copy(); b1.blit(s, (0, 0))
print("1) 픽셀 투명도만      :", tuple(b1.get_at((5, 5)))[:3], "(정상: 파랑에 빨강이 약간 섞인 색)")
s.set_alpha(200)
b2 = base.copy(); b2.blit(s, (0, 0))
print("2) set_alpha(200) 추가:", tuple(b2.get_at((5, 5)))[:3], "(정상: 1번보다 살짝 더 옅거나 비슷)")
t = pygame.Surface((10, 10), pygame.SRCALPHA)
b3 = base.copy(); b3.blit(t, (0, 0))
t.set_alpha(150)
b4 = base.copy(); b4.blit(t, (0, 0))
print("3) 완전 투명 + set_alpha(150):", tuple(b4.get_at((5, 5)))[:3], "(정상: 0,0,200 그대로. 까매지면 이 문제)")
